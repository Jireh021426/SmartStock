package com.smartstock.controller;

import com.smartstock.model.Expense;
import com.smartstock.service.ReportService.Kpi;
import com.smartstock.service.ReportService.RevenueTrend;

import java.math.BigDecimal;
import java.math.RoundingMode;
import java.nio.charset.StandardCharsets;
import java.time.LocalDate;
import java.util.List;
import java.util.Map;

final class DashboardCsv {
    private DashboardCsv() {}

    static byte[] render(LocalDate from, LocalDate to, Map<String, Object> report) {
        var csv = new StringBuilder("\uFEFFSection,Item,Value,Unit,Details\r\n");
        row(csv, "Range", "From", from, "", "Asia/Manila");
        row(csv, "Range", "To", to, "", "Asia/Manila");

        for (Object item : (List<?>) report.get("dashboardKpis")) {
            Kpi kpi = (Kpi) item;
            row(csv, "Summary", kpi.label(), kpi.amount(), "PHP",
                    kpi.change() == null ? "" : kpi.change() + "% vs previous period");
        }
        row(csv, "Sales breakdown", "Cash sales", report.get("cashSales"), "PHP", "");
        row(csv, "Sales breakdown", "GCash sales", report.get("gcashSales"), "PHP", "");
        row(csv, "Sales breakdown", "Utang sales", report.get("creditSales"), "PHP", "");
        var revenue = (BigDecimal) report.get("revenue");
        if (revenue.signum() > 0) {
            var paid = ((BigDecimal) report.get("cashSales")).add((BigDecimal) report.get("gcashSales"));
            row(csv, "Sales breakdown", "Paid at sale", paid.movePointRight(2).divide(revenue, 0, RoundingMode.HALF_UP), "%", "");
        }
        row(csv, "Collections breakdown", "Cash collected", report.get("cashCollected"), "PHP", "");
        row(csv, "Collections breakdown", "GCash collected", report.get("gcashCollected"), "PHP", "");
        row(csv, "Inventory indicators", "Current stock value", report.get("stockCostValue"), "PHP", "Current snapshot");
        row(csv, "Inventory indicators", "Current stock", report.get("currentStockKg"), "kg",
                Boolean.TRUE.equals(report.get("includesLegacyStock")) ? "Includes unverified legacy stock" : "Excludes LEGACY");
        row(csv, "Inventory indicators", "Non-sale stock out", report.get("lossKg"), "kg", "");
        row(csv, "Inventory indicators", "Estimated stock cost loss", report.get("estimatedLossCost"), "PHP", "");

        var trend = (RevenueTrend) report.get("revenueTrend");
        for (var point : trend.points()) {
            row(csv, trend.daily() ? "Daily revenue" : "Monthly revenue", point.label(),
                    point.amount(), "PHP", point.date().toString());
        }
        for (Object item : (List<?>) report.get("categorySales")) {
            var category = (Map<?, ?>) item;
            row(csv, "Sales by category", safeText(category.get("name").toString()),
                    category.get("total"), "PHP", category.get("percent") + "% of sales");
        }
        for (Object item : (List<?>) report.get("reportExpenses")) {
            Expense expense = (Expense) item;
            row(csv, "Expenses", safeText(expense.getCategory()), expense.getAmount(), "PHP",
                    expense.getIncurredAt() + " · " + expense.getDescription());
        }
        return csv.toString().getBytes(StandardCharsets.UTF_8);
    }

    private static void row(StringBuilder csv, String section, String item, Object value, String unit, String details) {
        csv.append(section).append(',').append(quoted(item)).append(',').append(value).append(',')
                .append(unit).append(',').append(quoted(details)).append("\r\n");
    }

    private static String safeText(String value) {
        String stripped = value.stripLeading();
        return !stripped.isEmpty() && "=+-@".indexOf(stripped.charAt(0)) >= 0 ? "'" + value : value;
    }

    private static String quoted(String value) {
        return "\"" + value.replace("\"", "\"\"") + "\"";
    }
}
