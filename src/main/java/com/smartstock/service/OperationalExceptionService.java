package com.smartstock.service;

import com.smartstock.model.*;
import com.smartstock.repository.*;
import org.springframework.security.core.Authentication;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import java.time.LocalDate;
import java.util.*;

@Service
public class OperationalExceptionService {
    public enum Severity { HIGH, MEDIUM, INFORMATION }
    public record Issue(String key, Severity severity, LocalDate date, String location, String employee,
                        String description, String link) {}

    private final EmployeeRepository employees;
    private final RemittanceRepository remittances;
    private final StockTransferRepository transfers;
    private final TransferResolutionRepository transferResolutions;
    private final PhysicalStockAuditRepository audits;
    private final SupplierPayableRepository payables;
    private final InventoryLossRequestRepository losses;
    private final SaleRepository sales;
    private final DailyStockClosingRepository closings;
    private final LocationInventoryRepository inventory;
    private final SecurityActivityRepository securityActivity;

    public OperationalExceptionService(EmployeeRepository employees, RemittanceRepository remittances,
            StockTransferRepository transfers, TransferResolutionRepository transferResolutions,
            PhysicalStockAuditRepository audits, SupplierPayableRepository payables,
            InventoryLossRequestRepository losses, SaleRepository sales, DailyStockClosingRepository closings,
            LocationInventoryRepository inventory, SecurityActivityRepository securityActivity) {
        this.employees = employees;
        this.remittances = remittances;
        this.transfers = transfers;
        this.transferResolutions = transferResolutions;
        this.audits = audits;
        this.payables = payables;
        this.losses = losses;
        this.sales = sales;
        this.closings = closings;
        this.inventory = inventory;
        this.securityActivity = securityActivity;
    }

    public boolean canInvestigate(Authentication auth) {
        return hasRole(auth, "ADMIN", "MANAGER", "AUDITOR");
    }

    @Transactional(readOnly = true)
    public boolean canSeeRemittanceOperations(Authentication auth) {
        if (hasRole(auth, "ADMIN", "MANAGER")) {
            return true;
        }
        return hasRole(auth, "AUDITOR") && employees.findByUsername(auth.getName().toLowerCase(Locale.ROOT))
                .filter(Employee::isRemittanceReviewer).isPresent();
    }

    @Transactional(readOnly = true)
    public List<Issue> issues(Authentication auth) {
        if (auth == null) {
            return List.of();
        }
        Employee employee = employees.findByUsername(auth.getName().toLowerCase(Locale.ROOT)).orElse(null);
        boolean operations = canInvestigate(auth);
        boolean finance = hasRole(auth, "ADMIN", "MANAGER");
        LocalDate today = BusinessDayGuard.today();
        List<Issue> result = new ArrayList<>();
        boolean remittanceOperations = finance || (employee != null && employee.isRemittanceReviewer());
        if (remittanceOperations || hasRole(auth, "CASHIER")) {
            for (Remittance row : remittances.findAllByOrderBySubmittedAtDesc()) {
                if (!remittanceOperations && (employee == null || !employee.getId().equals(row.getCashier().getId()))) {
                    continue;
                }
                if (row.getStatus() == Remittance.Status.SUBMITTED) {
                    result.add(remittance(row, "unverified", Severity.MEDIUM, "Remittance awaits verification."));
                }
                if (row.getStatus() == Remittance.Status.FLAGGED) {
                    if (row.getConfirmedCashVariance() != null && row.getConfirmedCashVariance().signum() < 0) {
                        result.add(remittance(row, "cash", Severity.HIGH, "Verified cash is below expected collections."));
                    }
                    if (row.getGcashVariance() != null && row.getGcashVariance().signum() != 0) {
                        result.add(remittance(row, "gcash", Severity.HIGH, "GCash declaration differs from expected collections."));
                    }
                }
            }
        }
        if (operations || hasRole(auth, "SENDER", "RECEIVER")) {
            Set<Long> resolved = operations ? transferResolutions.findAllByOrderByResolvedAtDescIdDesc().stream()
                    .map(r -> r.getTransfer().getId()).collect(java.util.stream.Collectors.toSet()) : Set.of();
            for (StockTransfer row : transfers.findAllByOrderByDispatchedAtDescIdDesc()) {
                boolean sender = employee != null && employee.getId().equals(row.getSender().getId());
                boolean receiver = employee != null && employee.getRole() == EmployeeRole.RECEIVER
                        && employee.getAssignedLocation() != null
                        && employee.getAssignedLocation().getId().equals(row.getDestinationLocation().getId());
                if (!operations && !sender && !receiver) {
                    continue;
                }
                LocalDate date = row.getDispatchedAt().toLocalDate();
                if (row.getStatus() == StockTransferStatus.DISPATCHED) {
                    boolean overdue = date.isBefore(today);
                    result.add(new Issue("transfer:" + row.getId(), overdue ? Severity.HIGH : Severity.MEDIUM,
                            date, row.getDestinationLocation().getName(), row.getSender().getFullName(),
                            overdue ? "Transfer confirmation is overdue." : "Transfer awaits confirmation.", "/transfers"));
                } else if (row.getStatus() == StockTransferStatus.DISCREPANCY && !resolved.contains(row.getId())) {
                    result.add(new Issue("transfer-discrepancy:" + row.getId(), Severity.HIGH, date,
                            row.getDestinationLocation().getName(), row.getSender().getFullName(),
                            "Received weight differs from dispatched weight.", "/transfers"));
                }
            }
        }
        if (operations) {
            addInventoryAlerts(result);
            addSalesAlerts(result, today);
        }
        if (hasRole(auth, "ADMIN")) {
            securityActivity.findTop100ByRecordedAtGreaterThanEqualOrderByRecordedAtDesc(today.minusDays(7).atStartOfDay())
                    .forEach(event -> result.add(new Issue("security:" + event.getId(),
                            event.getAction().equals("ADJUSTMENT_DENIED") ? Severity.HIGH : Severity.INFORMATION,
                            event.getRecordedAt().toLocalDate(), "", event.getActor(),
                            switch (event.getAction()) {
                                case "ADJUSTMENT_DENIED" -> "An adjustment request was denied for " + event.getOperation();
                                case "LOGIN_FAILED" -> "Sign-in failed using " + event.getOperation();
                                case "REMITTANCE_PERMISSION" -> "Auditor remittance permission changed (" + event.getOperation() + ")";
                                default -> "Employee signed in using " + event.getOperation();
                            }, "/notifications")));
        }
        if (finance) {
            payables.findAllByOrderByDueDateAscIdAsc().stream()
                    .filter(p -> p.getOutstanding().signum() > 0 && p.getDueDate().isBefore(today))
                    .forEach(p -> result.add(new Issue("supplier:" + p.getId(), Severity.HIGH, p.getDueDate(),
                            p.getSupplier().getName(), p.getRecordedBy(), "Supplier obligation is overdue.",
                            "/supplier-payables?supplierId=" + p.getSupplier().getId())));
        }
        return result.stream().sorted(Comparator.comparing(Issue::severity).thenComparing(Issue::date,
                Comparator.reverseOrder()).thenComparing(Issue::key)).toList();
    }

    private void addInventoryAlerts(List<Issue> result) {
        for (PhysicalStockAudit row : audits.findAllByOrderByCountedAtDescIdDesc()) {
            if (row.getStatus() == PhysicalStockAudit.Status.PENDING) {
                result.add(new Issue("audit:" + row.getId(), Severity.MEDIUM, row.getCountedAt().toLocalDate(),
                        row.getLocation().getName(), row.getAuditor().getFullName(), "Physical count awaits review.", "/audits"));
            }
        }
        for (InventoryLossRequest row : losses.findAllByOrderByIdDesc()) {
            if (row.getStatus() == InventoryLossRequest.Status.PENDING
                    || row.getStatus() == InventoryLossRequest.Status.APPROVED
                    && row.getCause() == InventoryLossRequest.Cause.UNEXPLAINED) {
                boolean shortage = row.getCause() == InventoryLossRequest.Cause.UNEXPLAINED;
                result.add(new Issue("inventory:" + row.getId(), shortage ? Severity.HIGH : Severity.MEDIUM,
                        row.getBusinessDate(), row.getLocation().getName(), row.getActor(),
                        shortage ? "Unexplained inventory shortage." : "Inventory adjustment awaits review.", "/inventory-loss"));
            }
        }
        for (LocationInventory position : inventory.findAll()) {
            if (position.getStockKg().signum() < 0) {
                result.add(new Issue("negative:" + position.getId(), Severity.HIGH, BusinessDayGuard.today(),
                        position.getLocation().getName(), "", "Negative inventory for " + position.getProduct().getName(),
                        "/locations"));
            }
        }
    }

    private void addSalesAlerts(List<Issue> result, LocalDate today) {
        LocalDate yesterday = today.minusDays(1);
        var closingRows = closings.findByBusinessDateOrderByIdDesc(yesterday);
        var reopenedBy = closingRows.stream().filter(c -> c.getReopenedBy() != null)
                .collect(java.util.stream.Collectors.groupingBy(DailyStockClosing::getReopenedBy));
        for (var reopened : reopenedBy.entrySet()) {
            if (reopened.getValue().size() >= 3) {
                var first = reopened.getValue().getFirst();
                result.add(new Issue("reopened-closing:" + first.getId(), Severity.MEDIUM, yesterday,
                        first.getLocation().getName(), reopened.getKey(), "Employee reopened three or more daily counts.",
                        "/daily-closing?date=" + yesterday));
            }
        }
        Set<String> observed = new HashSet<>();
        Map<String, Sale> previous = new HashMap<>();
        var periodSales = sales.findByBusinessDateGreaterThanEqualAndBusinessDateLessThan(today.minusDays(30), today.plusDays(1))
                .stream().sorted(Comparator.comparing(Sale::getSoldAt).thenComparing(Sale::getId)).toList();
        Map<String, Integer> shiftVolume = new HashMap<>();
        for (Sale row : periodSales) {
            if (row.getLocation() == null) {
                continue;
            }
            String location = row.getLocation().getName();
            String actor = row.getCashier() == null ? row.getRecordedBy() : row.getCashier().getFullName();
            if (row.getTotal().compareTo(row.getCostAtSale()) < 0) {
                result.add(new Issue("below-cost:" + row.getId(), Severity.HIGH, row.getBusinessDate(),
                        location, actor, "Recorded sale is below its acquisition cost.", "/sales"));
            }
            if (row.getCatalogPriceAtSale() != null && row.getPricePerKg().compareTo(
                    row.getCatalogPriceAtSale().multiply(new java.math.BigDecimal("0.85"))) < 0) {
                result.add(new Issue("discount:" + row.getId(), Severity.MEDIUM, row.getBusinessDate(),
                        location, actor, "Sale price was more than 15% below the catalog price recorded at sale.", "/sales"));
            }
            if (row.getCashier() != null && !row.isIndependentDelivery()) {
                String hour = row.getCashier().getId() + ":" + row.getSoldAt().truncatedTo(java.time.temporal.ChronoUnit.HOURS);
                if (shiftVolume.merge(hour, 1, Integer::sum) == 60) {
                    result.add(new Issue("sales-volume:" + row.getId(), Severity.INFORMATION, row.getBusinessDate(),
                            location, actor, "Cashier recorded 60 sales within one clock hour.", "/sales"));
                }
                String fingerprint = row.getCashier().getId() + ":" + row.getProduct().getId() + ":"
                        + row.getLocation().getId() + ":" + row.getWeightKg() + ":" + row.getTotal()
                        + ":" + row.getPaymentMethod();
                Sale last = previous.put(fingerprint, row);
                if (last != null && Math.abs(java.time.Duration.between(last.getSoldAt(), row.getSoldAt()).toSeconds()) <= 45) {
                    result.add(new Issue("similar-sale:" + Math.max(last.getId(), row.getId()), Severity.MEDIUM,
                            row.getBusinessDate(), location, actor, "Two similar sales were recorded within 45 seconds.", "/sales"));
                }
            }
            if (yesterday.equals(row.getBusinessDate()) && !row.isIndependentDelivery()
                    && "STALL".equalsIgnoreCase(row.getLocation().getLocationType())) {
                String key = "closing:" + yesterday + ":" + row.getLocation().getId() + ":" + row.getProduct().getId();
                if (observed.add(key) && closingRows.stream().noneMatch(c ->
                        c.getLocation().getId().equals(row.getLocation().getId())
                                && c.getProduct().getId().equals(row.getProduct().getId())
                                && c.getStatus() == DailyStockClosing.Status.APPROVED)) {
                    result.add(new Issue(key, Severity.MEDIUM, yesterday, location, actor,
                            "No approved closing for " + row.getProduct().getName() + ".", "/daily-closing?date=" + yesterday));
                }
            }
        }
    }

    private static Issue remittance(Remittance row, String type, Severity severity, String description) {
        return new Issue("remittance-" + type + ":" + row.getId(), severity, row.getBusinessDate(),
                row.getLocation().getName(), row.getCashier().getFullName(), description, "/remittances");
    }

    private static boolean hasRole(Authentication auth, String... roles) {
        return auth != null && auth.getAuthorities().stream()
                .anyMatch(a -> Arrays.stream(roles).anyMatch(role -> a.getAuthority().equals("ROLE_" + role)));
    }
}
