
package com.smartstock.service;

import com.smartstock.model.*;
import com.smartstock.repository.*;

import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.math.BigDecimal;
import java.math.RoundingMode;
import java.time.LocalDate;
import java.time.YearMonth;
import java.text.NumberFormat;
import java.time.format.DateTimeFormatter;
import java.time.temporal.ChronoUnit;
import java.util.ArrayList;
import java.util.Collection;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;

@Service
public class ReportService {

    private static final DateTimeFormatter REVENUE_MONTH_LABEL =
            DateTimeFormatter.ofPattern("MMM yy", Locale.ENGLISH);
    private static final DateTimeFormatter REVENUE_DAY_LABEL =
            DateTimeFormatter.ofPattern("d MMM", Locale.ENGLISH);
    private static final Locale PHILIPPINES = Locale.forLanguageTag("en-PH");
    private static final BigDecimal ZERO_REVENUE = BigDecimal.ZERO.setScale(2);

    private final SaleRepository sales;
    private final CreditPaymentRepository payments;
    private final ExpenseRepository expenses;
    private final ProductRepository products;
    private final StockMovementRepository movements;
    private final DashboardStock dashboardStock;

    public ReportService(
            SaleRepository sales,
            CreditPaymentRepository payments,
            ExpenseRepository expenses,
            ProductRepository products,
            StockMovementRepository movements, DashboardStock dashboardStock) {

        this.sales = sales;
        this.payments = payments;
        this.expenses = expenses;
        this.products = products;
        this.movements = movements;
        this.dashboardStock = dashboardStock;
    }

    private static BigDecimal sum(
            Collection<BigDecimal> numbers) {

        return numbers.stream()
                .reduce(BigDecimal.ZERO, BigDecimal::add);
    }

    private boolean isInventoryLoss(StockMovement movement) {

        if (movement.getType() != MovementType.STOCK_OUT) {
            return false;
        }

        MovementCategory category = movement.getCategory();

        // Transfers and sales are not inventory losses.
        if (category == MovementCategory.STOCK_TRANSFER
                || category == MovementCategory.SALE) {
            return false;
        }

        String reason = movement.getReason();

        // Compatibility with historical sale movements.
        if (reason != null && reason.startsWith("SALE #")) {
            return false;
        }

        // Explicit inventory-loss categories.
        if (category == MovementCategory.SPOILAGE
                || category == MovementCategory.DAMAGE
                || category == MovementCategory.MISSING_STOCK) {
            return true;
        }

        // Compatibility with existing approved physical audits.
        // Audit #2 was recorded as STOCK_ADJUSTMENT.
        // Only the known physical-audit reason pattern qualifies.
        return category == MovementCategory.STOCK_ADJUSTMENT
                && reason != null
                && reason.matches(
                        "Physical audit #[0-9]+ approved adjustment");
    }

    private BigDecimal lossValue(StockMovement movement) {

        // Preserve the amount recorded at transaction time.
        if (movement.getInventoryLossValue() != null) {
            return movement.getInventoryLossValue();
        }

        // Historical movements without a stored value:
        // estimate using the current product cost.
        // This is NOT a historical cost snapshot.
        BigDecimal currentCost =
                movement.getProduct().getCostPerKg();

        if (currentCost == null) {
            return BigDecimal.ZERO.setScale(2);
        }

        return movement.getWeightKg()
                .multiply(currentCost)
                .setScale(2, RoundingMode.HALF_UP);
    }

    @Transactional(readOnly = true)
    public Map<String, Object> daily(LocalDate date) {
        if (date == null) {
            throw new IllegalArgumentException(
                    "Report date is required");
        }
        return report(date, date.plusDays(1));
    }

    @Transactional(readOnly = true)
    public Map<String, Object> monthly(LocalDate date, YearMonth firstMonth, YearMonth lastMonth) {
        return report(firstMonth.atDay(1), lastMonth.plusMonths(1).atDay(1));
    }

    @Transactional(readOnly = true)
    public Map<String, Object> dashboard(LocalDate start, LocalDate end) {
        var inventoryLosses = inventoryLosses();
        var currentSales = salesInRange(start, end);
        var current = financials(start, end, inventoryLosses, currentSales);
        long duration = ChronoUnit.DAYS.between(start, end);
        var previousStart = start.minusDays(duration);
        var previous = financials(previousStart, start, inventoryLosses, salesInRange(previousStart, start));
        addDetails(currentSales, current, dashboardStock.excludedBySku());
        current.put("includesLegacyStock", dashboardStock.includeLegacy());
        current.put("dashboardKpis", List.of(
                kpi("Total sales", "revenue", current, previous, false, false),
                kpi("Money collected", "collected", current, previous, false, false),
                kpi("Gross profit", "gross", current, previous, false, false),
                kpi("Cost of goods sold", "cost", current, previous, true, false),
                kpi("Operating expenses", "expenses", current, previous, true, false),
                kpi("Estimated result", "estimatedResult", current, previous, true, true)));
        return current;
    }

    private static Kpi kpi(String label, String key, Map<String, Object> current, Map<String, Object> previous,
                           boolean secondary, boolean result) {
        var amount = (BigDecimal) current.get(key);
        var baseline = (BigDecimal) previous.get(key);
        BigDecimal change = baseline.signum() == 0 ? null
                : amount.subtract(baseline).movePointRight(2).divide(baseline.abs(), 1, RoundingMode.HALF_UP);
        return new Kpi(label, amount, change, secondary, result);
    }

    public record Kpi(String label, BigDecimal amount, BigDecimal change, boolean secondary, boolean result) {}

    private List<StockMovement> inventoryLosses() {
        return movements.findAllByOrderByRecordedAtDescIdDesc().stream().filter(this::isInventoryLoss).toList();
    }

    private Map<String, Object> report(LocalDate start, LocalDate end) {
        var recordedSales = salesInRange(start, end);
        var report = financials(start, end, inventoryLosses(), recordedSales);
        addDetails(recordedSales, report, Map.of());
        return report;
    }

    private Map<String, Object> financials(LocalDate startDate, LocalDate endDate,
                                          List<StockMovement> inventoryLosses, List<Sale> reportSales) {
        var start = startDate.atStartOfDay();
        var end = endDate.atStartOfDay();

        // Book sales and repayments on their business date. Legacy records
        // without that date use the original transaction timestamp.
        List<CreditPayment> reportPayments = new ArrayList<>(payments
                .findByBusinessDateGreaterThanEqualAndBusinessDateLessThan(startDate, endDate));
        reportPayments.addAll(payments.findByBusinessDateIsNullAndPaidAtGreaterThanEqualAndPaidAtLessThan(start, end));

        var reportExpenses = expenses
                .findByIncurredAtGreaterThanEqualAndIncurredAtLessThanOrderByIncurredAtDesc(start, end);

        var lossMovements = inventoryLosses.stream()
                .filter(movement -> !movement.getBusinessDate().isBefore(startDate)
                        && movement.getBusinessDate().isBefore(endDate))
                .toList();

        RevenueTrend revenueTrend = revenueTrend(startDate, endDate, reportSales);
        BigDecimal revenue = revenueTrend.total();

        BigDecimal cost = sum(
                reportSales.stream()
                        .map(Sale::getCostAtSale)
                        .toList());

        BigDecimal cashSales = sum(
                reportSales.stream()
                        .filter(s ->
                                s.getPaymentMethod()
                                        == PaymentMethod.CASH)
                        .map(Sale::getTotal)
                        .toList());

        BigDecimal gcashSales = sum(
                reportSales.stream()
                        .filter(s ->
                                s.getPaymentMethod()
                                        == PaymentMethod.GCASH)
                        .map(Sale::getTotal)
                        .toList());

        BigDecimal creditSales = sum(
                reportSales.stream()
                        .filter(s ->
                                s.getPaymentMethod()
                                        == PaymentMethod.CREDIT)
                        .map(Sale::getTotal)
                        .toList());

        BigDecimal cashRepay = sum(
                reportPayments.stream()
                        .filter(x ->
                                x.getMethod()
                                        == PaymentMethod.CASH)
                        .map(CreditPayment::getAmount)
                        .toList());

        BigDecimal gcashRepay = sum(
                reportPayments.stream()
                        .filter(x ->
                                x.getMethod()
                                        == PaymentMethod.GCASH)
                        .map(CreditPayment::getAmount)
                        .toList());

        BigDecimal expenseTotal = sum(
                reportExpenses.stream()
                        .map(Expense::getAmount)
                        .toList());

        BigDecimal lossKg = sum(
                lossMovements.stream()
                        .map(StockMovement::getWeightKg)
                        .toList());

        BigDecimal estimatedLossCost = sum(
                lossMovements.stream()
                        .map(this::lossValue)
                        .toList());

        BigDecimal gross = revenue.subtract(cost);

        BigDecimal collected =
                cashSales.add(cashRepay)
                        .add(gcashSales)
                        .add(gcashRepay);

        BigDecimal estimatedResult =
                gross.subtract(expenseTotal)
                        .subtract(estimatedLossCost);

        Map<String, Object> m =
                new LinkedHashMap<>();

        m.put("revenue", revenue);
        m.put("cost", cost);
        m.put("gross", gross);

        m.put("cashSales", cashSales);
        m.put("gcashSales", gcashSales);
        m.put("creditSales", creditSales);

        m.put(
                "cashCollected",
                cashSales.add(cashRepay));

        m.put(
                "gcashCollected",
                gcashSales.add(gcashRepay));

        m.put("collected", collected);
        m.put("expenses", expenseTotal);

        m.put("lossKg", lossKg);
        m.put("estimatedLossCost", estimatedLossCost);

        m.put("estimatedResult", estimatedResult);
        m.put("reportExpenses", reportExpenses);
        m.put("revenueTrend", revenueTrend);
        m.put("hasSales", !reportSales.isEmpty());
        return m;
    }

    private void addDetails(List<Sale> recordedSales, Map<String, Object> m, Map<String, BigDecimal> excluded) {
        var catalog = products.findAll();
        var stock = catalog.stream().collect(java.util.stream.Collectors.toMap(Product::getSku,
                product -> product.getStockKg().subtract(excluded.getOrDefault(product.getSku(), BigDecimal.ZERO))));
        // NOTE:
        // This is the CURRENT inventory value, not the
        // historical closing inventory value for 'date'.
        BigDecimal stockCostValue = sum(
                catalog.stream()
                        .map(product -> stock.get(product.getSku()).multiply(product.getCostPerKg())
                                .setScale(2, RoundingMode.HALF_UP))
                        .toList());

        Map<String, BigDecimal> byCategory =
                new LinkedHashMap<>();

        for (Sale s : recordedSales) {

            String category =
                    s.getProduct().getCategory();

            if (category == null || category.isBlank()) {
                category = "Other";
            }

            byCategory.merge(
                    category,
                    s.getTotal(),
                    BigDecimal::add);
        }

        BigDecimal categoryTotal =
                sum(byCategory.values());

        List<Map<String, Object>> categorySales =
                byCategory.entrySet()
                        .stream()
                        .sorted(
                                Map.Entry
                                        .<String, BigDecimal>comparingByValue()
                                        .reversed())
                        .map(entry -> {

                            Map<String, Object> row =
                                    new LinkedHashMap<>();

                            row.put(
                                    "name",
                                    entry.getKey());

                            row.put(
                                    "total",
                                    entry.getValue());

                            row.put(
                                    "percent",
                                    categoryTotal.signum() == 0
                                            ? BigDecimal.ZERO
                                            : entry.getValue()
                                                    .multiply(
                                                            BigDecimal.valueOf(100))
                                                    .divide(
                                                            categoryTotal,
                                                            1,
                                                            RoundingMode.HALF_UP));

                            return row;
                        })
                        .toList();

        m.put("stockCostValue", stockCostValue);
        m.put("currentStockKg", sum(stock.values()));
        m.put("lowStockCount", catalog.stream()
                .filter(product -> stock.get(product.getSku()).compareTo(product.getLowStockKg()) <= 0).count());
        Map<String, BigDecimal> byLocation = new LinkedHashMap<>();
        Map<String, BigDecimal> byProduct = new LinkedHashMap<>();
        Map<String, BigDecimal> grossByLocation = new LinkedHashMap<>();
        Map<String, BigDecimal> grossByProduct = new LinkedHashMap<>();
        for (Sale sale : recordedSales) {
            String location = sale.getLocation() == null ? "Unassigned / legacy" : sale.getLocation().getName();
            byLocation.merge(location, sale.getTotal(), BigDecimal::add);
            byProduct.merge(sale.getProductName(), sale.getTotal(), BigDecimal::add);
            BigDecimal gross = sale.getTotal().subtract(sale.getCostAtSale());
            grossByLocation.merge(location, gross, BigDecimal::add);
            grossByProduct.merge(sale.getProductName(), gross, BigDecimal::add);
        }
        m.put("insightLocations", byLocation);
        m.put("insightProducts", byProduct);
        m.put("insightPrices", catalog.stream().map(p -> Map.of(
                "name", p.getName(), "cost", p.getCostPerKg(), "price", p.getPrice(),
                "kg", stock.get(p.getSku()))).toList());
        m.put("locationChartSales", chartRows(byLocation));
        m.put("productChartSales", chartRows(byProduct));
        m.put("locationGrossProfit", chartRows(grossByLocation));
        m.put("productGrossProfit", chartRows(grossByProduct));
        m.put("categorySales", categorySales);
        m.put("categoryTotal", categoryTotal);
    }

    private List<Map.Entry<String, BigDecimal>> chartRows(Map<String, BigDecimal> values) {
        return values.entrySet().stream().sorted(Map.Entry.<String, BigDecimal>comparingByValue().reversed()).toList();
    }

    private List<Sale> salesInRange(LocalDate start, LocalDate end) {
        List<Sale> recordedSales = new ArrayList<>(sales
                .findByBusinessDateGreaterThanEqualAndBusinessDateLessThan(start, end));
        recordedSales.addAll(sales.findByBusinessDateIsNullAndSoldAtGreaterThanEqualAndSoldAtLessThan(
                start.atStartOfDay(), end.atStartOfDay()));
        return recordedSales;
    }

    private RevenueTrend revenueTrend(LocalDate start, LocalDate end, List<Sale> recordedSales) {
        boolean daily = ChronoUnit.DAYS.between(start, end) <= 31;
        Map<LocalDate, BigDecimal> buckets = new LinkedHashMap<>();
        for (LocalDate point = daily ? start : start.withDayOfMonth(1);
             point.isBefore(end); point = daily ? point.plusDays(1) : point.plusMonths(1)) {
            buckets.put(point, ZERO_REVENUE);
        }
        for (Sale sale : recordedSales) {
            LocalDate date = sale.getBusinessDate();
            buckets.merge(daily ? date : date.withDayOfMonth(1), sale.getTotal(), BigDecimal::add);
        }

        NumberFormat pesos = NumberFormat.getCurrencyInstance(PHILIPPINES);
        var format = daily ? REVENUE_DAY_LABEL : REVENUE_MONTH_LABEL;
        List<RevenuePoint> points = buckets.entrySet().stream()
                .map(row -> new RevenuePoint(row.getKey(), row.getKey().format(format),
                        row.getValue(), pesos.format(row.getValue())))
                .toList();
        BigDecimal total = sum(buckets.values());
        return new RevenueTrend(daily, points, total, pesos.format(total));
    }

    public record RevenuePoint(LocalDate date, String label, BigDecimal amount, String formattedAmount) {}

    public record RevenueTrend(boolean daily, List<RevenuePoint> points, BigDecimal total, String formattedTotal) {}

    @Transactional
    public int addExpenses(java.util.List<String> categories, java.util.List<String> amounts,
                           java.util.List<String> descriptions) {
        if (categories == null || amounts == null || descriptions == null || amounts.isEmpty()
                || categories.size() != amounts.size() || descriptions.size() != amounts.size()) {
            throw new IllegalArgumentException("Check the expense rows and try again.");
        }
        var batch = new java.util.ArrayList<Expense>();
        for (int i = 0; i < amounts.size(); i++) {
            String category = categories.get(i).strip();
            String amount = amounts.get(i).strip();
            String note = descriptions.get(i).strip();
            if (category.isEmpty() || category.length() > 255 || note.length() > 255
                    || !amount.matches("[0-9]{1,12}([.][0-9]{1,2})?") || new BigDecimal(amount).signum() <= 0) {
                throw new IllegalArgumentException("Check expense row " + (i + 1) + " and enter a positive amount with up to two decimals.");
            }
            batch.add(new Expense(category, new BigDecimal(amount), note.isEmpty() ? "—" : note));
        }
        expenses.saveAll(batch);
        return batch.size();
    }
}
