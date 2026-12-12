package com.smartstock.service;

import com.smartstock.model.*;
import com.smartstock.repository.*;
import org.springframework.security.core.Authentication;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.time.ZoneId;
import java.util.*;

@Service
public class DailyStockClosingService {
    private static final ZoneId ZONE = ZoneId.of("Asia/Manila");
    private static final BigDecimal ZERO_KG = new BigDecimal("0.000");
    private static final BigDecimal ZERO_PESOS = new BigDecimal("0.00");

    private final DailyStockClosingRepository closings;
    private final ProductRepository products;
    private final StockLocationRepository locations;
    private final LocationInventoryRepository inventories;
    private final StockMovementRepository movements;
    private final SaleRepository sales;
    private final RemittanceRepository remittances;
    private final StockTransferRepository transfers;
    private final TransferResolutionRepository resolutions;
    private final PhysicalStockAuditRepository audits;
    private final RemittanceService collectionService;
    private final ExpenseRepository expenses;

    public DailyStockClosingService(DailyStockClosingRepository closings,
                                    ProductRepository products,
                                    StockLocationRepository locations,
                                    LocationInventoryRepository inventories,
                                    StockMovementRepository movements,
                                    SaleRepository sales, RemittanceRepository remittances,
                                    StockTransferRepository transfers, TransferResolutionRepository resolutions,
                                    PhysicalStockAuditRepository audits, RemittanceService collectionService, ExpenseRepository expenses) {
        this.closings = closings;
        this.products = products;
        this.locations = locations;
        this.inventories = inventories;
        this.movements = movements;
        this.sales = sales;
        this.remittances = remittances;
        this.transfers = transfers;
        this.resolutions = resolutions;
        this.audits = audits;
        this.collectionService = collectionService;
        this.expenses = expenses;
    }

    public record SalesTotals(BigDecimal kg, BigDecimal revenue,
                              BigDecimal cash, BigDecimal gcash, BigDecimal credit) { }

    public record DailySummary(LocalDate date, BigDecimal recordedKg,
                               BigDecimal recordedRevenue, BigDecimal cashSales,
                               BigDecimal gcashSales, BigDecimal creditSales,
                               BigDecimal potentialUnrecordedKg,
                               BigDecimal potentialRevenue, List<DailyStockClosing> closings,
                               Map<Long, StockReconciliation> stock, FinancialReconciliation finances) { }

    public record StockReconciliation(BigDecimal opening, BigDecimal incoming, BigDecimal sold,
                                      BigDecimal transferOut, BigDecimal otherOut) {}
    public record FinancialReconciliation(BigDecimal expectedCollections, BigDecimal actualCollections,
                                          BigDecimal verifiedCollections, long awaitingReconciliation,
                                          BigDecimal grossProfit, BigDecimal companyExpenses) {}

    private StockReconciliation stockFor(DailyStockClosing row) {
        LocalDate date = row.getBusinessDate();
        var activity = movements.forClosing(row.getLocation().getId(), row.getProduct().getId(), date,
                date.atStartOfDay(), date.plusDays(1).atStartOfDay(), row.getCountedAt());
        BigDecimal incoming = ZERO_KG, sold = ZERO_KG, transferOut = ZERO_KG, otherOut = ZERO_KG;
        for (var movement : activity) {
            var weight = movement.getWeightKg();
            if (movement.getType() == MovementType.STOCK_IN) incoming = incoming.add(weight);
            else if (movement.getCategory() == MovementCategory.SALE) sold = sold.add(weight);
            else if (movement.getCategory() == MovementCategory.STOCK_TRANSFER) transferOut = transferOut.add(weight);
            else otherOut = otherOut.add(weight);
        }
        return new StockReconciliation(row.getBookKg().subtract(incoming).add(sold).add(transferOut).add(otherOut),
                incoming, sold, transferOut, otherOut);
    }

    private FinancialReconciliation financials(LocalDate date, List<Sale> daySales) {
        var receipts = remittances.findByBusinessDate(date);
        BigDecimal expected = ZERO_PESOS;
        Set<Long> expectedCashiers = new HashSet<>();
        long unverified = 0;
        for (var cashier : daySales.stream().map(Sale::getCashier).distinct().toList()) {
            var account = collectionService.expected(cashier, date);
            expected = expected.add(account.cash()).add(account.gcash());
            expectedCashiers.add(cashier.getId());
            if (account.cash().add(account.gcash()).signum() > 0 && receipts.stream()
                    .noneMatch(r -> r.getCashier().getId().equals(cashier.getId()))) {
                unverified++;
            }
        }
        BigDecimal actual = ZERO_PESOS, verified = ZERO_PESOS;
        for (var receipt : receipts) {
            if (expectedCashiers.add(receipt.getCashier().getId())) {
                expected = expected.add(receipt.getExpectedCash()).add(receipt.getExpectedGcash());
            }
            if (receipt.getConfirmedCash() != null && receipt.getConfirmedGcash() != null) {
                BigDecimal counted = receipt.getConfirmedCash().add(receipt.getConfirmedGcash());
                actual = actual.add(counted);
                if (receipt.getStatus() == Remittance.Status.VERIFIED) verified = verified.add(counted);
            }
            if (receipt.getStatus() != Remittance.Status.VERIFIED) unverified++;
        }
        BigDecimal gross = daySales.stream().map(sale -> sale.getTotal().subtract(sale.getCostAtSale()))
                .reduce(ZERO_PESOS, BigDecimal::add);
        BigDecimal expense = expenses.findByIncurredAtGreaterThanEqualAndIncurredAtLessThanOrderByIncurredAtDesc(
                date.atStartOfDay(), date.plusDays(1).atStartOfDay()).stream().map(Expense::getAmount)
                .reduce(ZERO_PESOS, BigDecimal::add);
        return new FinancialReconciliation(expected, actual, verified, unverified, gross, expense);
    }

    private void requireRole(Authentication auth, String... allowed) {
        if (auth == null || !auth.isAuthenticated()) {
            throw new IllegalArgumentException("Login required");
        }
        boolean authorized = Arrays.stream(allowed).anyMatch(role ->
                auth.getAuthorities().stream().anyMatch(a -> a.getAuthority().equals("ROLE_" + role)));
        if (!authorized) throw new IllegalArgumentException("You do not have permission for daily closings");
    }

    private boolean isCompanyStall(StockLocation location) {
        return location != null && location.isActive() &&
                "STALL".equalsIgnoreCase(location.getLocationType()) &&
                !"LEGACY".equalsIgnoreCase(location.getCode());
    }

    private void validateDate(LocalDate date) {
        if (date == null || date.isAfter(LocalDate.now(ZONE))) {
            throw new IllegalArgumentException("Choose a valid current or past business date");
        }
    }

    /** Cashier-recorded sales at company stalls; independent deliveries are excluded. */
    private List<Sale> salesForDate(LocalDate date) {
        var current = new ArrayList<>(sales.findByBusinessDate(date));
        current.addAll(sales.findByBusinessDateIsNullAndSoldAtGreaterThanEqualAndSoldAtLessThan(
                date.atStartOfDay(), date.plusDays(1).atStartOfDay()));
        return current.stream()
                .filter(s -> s.getCashier() != null && s.getDeliveryReference() == null &&
                        s.getLocation() != null &&
                        "STALL".equalsIgnoreCase(s.getLocation().getLocationType()))
                .toList();
    }

    private SalesTotals totalsFor(List<Sale> entries, Long locationId, Long productId) {
        BigDecimal kg = ZERO_KG;
        BigDecimal revenue = ZERO_PESOS;
        BigDecimal cash = ZERO_PESOS;
        BigDecimal gcash = ZERO_PESOS;
        BigDecimal credit = ZERO_PESOS;
        for (Sale sale : entries) {
            if ((locationId == null || sale.getLocation().getId().equals(locationId)) &&
                (productId == null || sale.getProduct().getId().equals(productId))) {
                kg = kg.add(sale.getWeightKg());
                revenue = revenue.add(sale.getTotal());
                if (sale.getPaymentMethod() == PaymentMethod.CASH) {
                    cash = cash.add(sale.getTotal());
                } else if (sale.getPaymentMethod() == PaymentMethod.GCASH) {
                    gcash = gcash.add(sale.getTotal());
                } else if (sale.getPaymentMethod() == PaymentMethod.CREDIT) {
                    credit = credit.add(sale.getTotal());
                }
            }
        }
        return new SalesTotals(kg.setScale(3), revenue.setScale(2),
                cash.setScale(2), gcash.setScale(2), credit.setScale(2));
    }

    @Transactional(readOnly = true)
    public DailySummary summary(LocalDate date) {
        validateDate(date);
        List<DailyStockClosing> history = closings.findByBusinessDateOrderByIdDesc(date);
        var daySales = salesForDate(date);
        SalesTotals booked = totalsFor(daySales, null, null);
        BigDecimal estimatedKg = ZERO_KG;
        BigDecimal estimatedRevenue = ZERO_PESOS;
        Set<String> seen = new HashSet<>();
        // Only the newest non-rejected closing per product and stall contributes
        // to estimates. Old rejected counts must never be double counted.
        for (DailyStockClosing closing : history) {
            String key = closing.getLocation().getId() + ":" + closing.getProduct().getId();
            if (seen.add(key) && closing.getStatus() != DailyStockClosing.Status.REJECTED
                    && closing.getBusinessDate().equals(LocalDate.now(ZONE))) {
                estimatedKg = estimatedKg.add(closing.getPotentialUnrecordedKg());
                estimatedRevenue = estimatedRevenue.add(closing.getPotentialUnrecordedRevenue());
            }
        }
        return new DailySummary(date, booked.kg(), booked.revenue(),
                booked.cash(), booked.gcash(), booked.credit(),
                estimatedKg, estimatedRevenue, history, history.stream()
                        .collect(java.util.stream.Collectors.toMap(DailyStockClosing::getId, this::stockFor)),
                financials(date, daySales));
    }

    @Transactional
    public Long submit(Authentication auth, DailyClosingForm form) {
        requireRole(auth, "ADMIN", "MANAGER", "AUDITOR");
        if (form == null || form.getLocationId() == null || form.getProductId() == null ||
                form.getCountedKg() == null || form.getCountedKg().signum() < 0 ||
                form.getCountedKg().scale() > 3 || form.getNote() == null ||
                form.getNote().isBlank() || form.getNote().trim().length() > 1000) {
            throw new IllegalArgumentException("Provide a valid physical count and explanation");
        }
        validateDate(form.getBusinessDate());
        // A count entered today cannot prove the book position on a prior date.
        // Past-dated submissions are therefore disallowed until historical
        // inventory reconstruction and date-aware transfers are implemented.
        if (!form.getBusinessDate().equals(LocalDate.now(ZONE))) {
            throw new IllegalArgumentException(
                    "Historical closing counts are not supported yet. " +
                    "Choose today's date; backdating would compare old counts against today's inventory.");
        }

        // Product row lock serializes a count with sales, transfers and other
        // inventory updates, and with concurrent duplicate closing submissions.
        Product product = products.findLockedById(form.getProductId())
                .orElseThrow(() -> new IllegalArgumentException("Product not found"));
        StockLocation location = locations.findById(form.getLocationId())
                .orElseThrow(() -> new IllegalArgumentException("Location not found"));
        if (!isCompanyStall(location)) {
            throw new IllegalArgumentException("Daily closing is only for active company stalls");
        }
        boolean existing = closings.findByBusinessDateAndLocationIdAndProductIdOrderByIdDesc(
                        form.getBusinessDate(), location.getId(), product.getId()).stream()
                 .anyMatch(c -> c.getStatus() == DailyStockClosing.Status.PENDING
                        || c.getStatus() == DailyStockClosing.Status.APPROVED);
        if (existing) {
            throw new IllegalStateException(
                    "This stall/product already has an open or approved closing for the date. " +
                    "Reject the pending count before submitting a corrected one.");
        }

        BigDecimal bookKg = inventories.findLockedByLocationAndProduct(
                        location.getId(), product.getId())
                .map(LocationInventory::getStockKg).orElse(ZERO_KG);
        SalesTotals recorded = totalsFor(salesForDate(form.getBusinessDate()),
                location.getId(), product.getId());
        BigDecimal price = product.getPrice();
        if (price == null || price.signum() < 0) {
            throw new IllegalStateException("Product selling price is invalid");
        }

        DailyStockClosing closing = new DailyStockClosing(
                location, product, form.getBusinessDate(), bookKg,
                form.getCountedKg(), recorded.kg(), recorded.revenue(), price,
                auth.getName(), form.getNote());
        return closings.saveAndFlush(closing).getId();
    }

    private List<String> reconciliationIssues(DailyStockClosing closing, List<Sale> daySales) {
        Long locationId = closing.getLocation().getId();
        Long productId = closing.getProduct().getId();
        LocalDate date = closing.getBusinessDate();
        var issues = new ArrayList<String>();
        var submitted = remittances.findByBusinessDate(date).stream()
                .filter(r -> r.getLocation().getId().equals(locationId)).toList();
        boolean missing = daySales.stream().filter(s -> s.getLocation().getId().equals(locationId))
                .map(Sale::getCashier).distinct().anyMatch(cashier -> {
                    var expected = collectionService.expected(cashier, date);
                    return expected.cash().add(expected.gcash()).signum() > 0 && submitted.stream()
                            .noneMatch(r -> r.getCashier().getId().equals(cashier.getId())
                                    && r.getStatus() == Remittance.Status.VERIFIED);
                });
        if (missing || submitted.stream().anyMatch(r -> r.getStatus() != Remittance.Status.VERIFIED)) {
            issues.add("Stall collections require verified remittances.");
        }
        if (transfers.pendingAt(locationId, productId,
                List.of(StockTransferStatus.DISPATCHED, StockTransferStatus.DISCREPANCY)).stream()
                .anyMatch(t -> t.getStatus() == StockTransferStatus.DISPATCHED
                        || !resolutions.existsByTransferId(t.getId()))) {
            issues.add("A related transfer requires confirmation or discrepancy resolution.");
        }
        if (audits.existsByLocationIdAndProductIdAndStatus(locationId, productId, PhysicalStockAudit.Status.PENDING)) {
            issues.add("A related physical audit awaits review.");
        }
        return issues;
    }

    @Transactional
    public void reopen(Authentication auth, Long id, String reason) {
        requireRole(auth, "ADMIN", "MANAGER");
        Long productId = closings.productId(id)
                .orElseThrow(() -> new IllegalArgumentException("Closing count not found"));
        products.findLockedById(productId).orElseThrow(() -> new IllegalArgumentException("Product not found"));
        closings.findById(id).orElseThrow().reopen(auth.getName(), reason);
    }

    @Transactional
    public void review(Authentication auth, Long id, boolean approve, String note) {
        review(auth, id, approve, note, false);
    }

    @Transactional
    public void review(Authentication auth, Long id, boolean approve, String note, boolean allowException) {
        requireRole(auth, "ADMIN", "MANAGER");
        if (id == null) throw new IllegalArgumentException("Closing ID is required");
        Long productId = closings.productId(id)
                .orElseThrow(() -> new IllegalArgumentException("Closing count not found"));
        Product product = products.findLockedById(productId)
                .orElseThrow(() -> new IllegalArgumentException("Product not found"));
        DailyStockClosing closing = closings.findById(id).orElseThrow();
        if (closing.getStatus() != DailyStockClosing.Status.PENDING) {
            throw new IllegalStateException("Closing has already been reviewed");
        }
        if (approve) {
            if (!closing.getBusinessDate().equals(LocalDate.now(ZONE))) {
                throw new IllegalStateException("A historical count cannot be approved against current stock");
            }
            BigDecimal current = inventories.findLockedByLocationAndProduct(
                            closing.getLocation().getId(), product.getId())
                    .map(LocationInventory::getStockKg).orElse(ZERO_KG);
            if (current.compareTo(closing.getBookKg()) != 0 ||
                    movements.existsByProductIdAndLocationIdAndRecordedAtAfter(
                            product.getId(), closing.getLocation().getId(), closing.getCountedAt())) {
                throw new IllegalStateException("Inventory changed after counting. Reject and recount.");
            }
            var daySales = salesForDate(closing.getBusinessDate());
            SalesTotals now = totalsFor(daySales,
                    closing.getLocation().getId(), product.getId());
            if (now.kg().compareTo(closing.getRecordedSalesKg()) != 0 ||
                    now.revenue().compareTo(closing.getRecordedRevenue()) != 0) {
                throw new IllegalStateException("Recorded sales changed after counting. Reject and recount.");
            }
            var issues = reconciliationIssues(closing, daySales);
            if (!issues.isEmpty()) {
                if (!allowException) {
                    throw new IllegalStateException("Reconciliation incomplete. " + String.join(" ", issues));
                }
                closing.recordReconciliationException(String.join(" ", issues));
            }
        }
        closing.review(auth.getName(), approve, note);
        // No stock adjustment or sale is created: confirmed on-hand stock is
        // already the next day's opening book stock unless new activity occurs.
    }
}
