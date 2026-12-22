
package com.smartstock.controller;

import com.smartstock.config.NavigationModelAdvice.NavigationPermissions;
import com.smartstock.service.DashboardForecastService;
import com.smartstock.service.ReportService;
import com.smartstock.service.DashboardInsights;
import com.smartstock.model.CustomerType;
import com.smartstock.repository.CustomerRepository;

import org.springframework.format.annotation.DateTimeFormat;
import org.springframework.http.HttpHeaders;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.stereotype.Controller;
import org.springframework.ui.Model;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.ModelAttribute;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.servlet.mvc.support.RedirectAttributes;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.time.YearMonth;
import java.time.ZoneId;
import java.time.format.DateTimeParseException;
import java.time.temporal.ChronoUnit;

@Controller
public class ReportController {

    private static final ZoneId BUSINESS_ZONE = ZoneId.of("Asia/Manila");

    private final DashboardInsights insights;
    private final ReportService reports;
    private final DashboardForecastService forecasts;
    private final CustomerRepository customers;

    public ReportController(ReportService reports, DashboardForecastService forecasts, CustomerRepository customers, DashboardInsights insights) {
        this.insights = insights;
        this.reports = reports;
        this.forecasts = forecasts;
        this.customers = customers;
    }

    @GetMapping({"/", "/dashboard"})
    public String dashboard(
            @RequestParam(required = false) String from,
            @RequestParam(required = false) String to,
            @RequestParam(required = false) String revenueFrom,
            @RequestParam(required = false) String revenueTo,
            @RequestParam(required = false) @DateTimeFormat(iso = DateTimeFormat.ISO.DATE) LocalDate date,
            @RequestParam(defaultValue = "") String preset,
            @ModelAttribute("nav") NavigationPermissions permissions,
            Model model) {

        LocalDate today = LocalDate.now(BUSINESS_ZONE);
        DateRange range;
        try {
            range = resolveRange(from, to, revenueFrom, revenueTo, date, preset, today);
        } catch (DateTimeParseException e) {
            model.addAttribute("revenueRangeError", "Enter valid From and To dates.");
            range = monthToDate(today);
        } catch (IllegalArgumentException e) {
            model.addAttribute("revenueRangeError", e.getMessage());
            range = monthToDate(today);
        }

        var report = reports.dashboard(range.from(), range.to().plusDays(1));
        model.addAllAttributes(report);
        model.addAttribute("periodStart", range.from());
        model.addAttribute("periodLastDay", range.to());
        model.addAttribute("inputFrom", from == null ? range.from().toString() : from);
        model.addAttribute("inputTo", to == null ? range.to().toString() : to);
        boolean custom = from != null || to != null || revenueFrom != null || revenueTo != null || date != null;
        model.addAttribute("preset", custom && (preset.isEmpty() || from != null || to != null)
                ? "" : displayPreset(preset));
        var trend = (ReportService.RevenueTrend) report.get("revenueTrend");
        var firstMonth = YearMonth.from(range.from());
        var currentMonth = YearMonth.from(today);
        model.addAttribute("incompleteMonthIndex", !trend.daily()
                && !currentMonth.isBefore(firstMonth) && !currentMonth.isAfter(YearMonth.from(range.to()))
                ? ChronoUnit.MONTHS.between(firstMonth, currentMonth) : -1);
        model.addAttribute("outstandingUtangCount",
                customers.countByCustomerTypeAndBalanceGreaterThan(CustomerType.RETAIL, BigDecimal.ZERO));
        if (permissions.isAdmin()) {
            model.addAttribute("forecast", forecasts.currentForecast());
            model.addAttribute("insights", insights.snapshot(today));
        }

        return "dashboard";
    }

    @GetMapping(value = "/dashboard/export", produces = "text/csv")
    public ResponseEntity<byte[]> export(
            @RequestParam(required = false) String from,
            @RequestParam(required = false) String to,
            @RequestParam(required = false) String revenueFrom,
            @RequestParam(required = false) String revenueTo,
            @RequestParam(required = false) @DateTimeFormat(iso = DateTimeFormat.ISO.DATE) LocalDate date,
            @RequestParam(defaultValue = "") String preset) {
        DateRange range;
        try {
            range = resolveRange(from, to, revenueFrom, revenueTo, date, preset, LocalDate.now(BUSINESS_ZONE));
        } catch (DateTimeParseException | IllegalArgumentException e) {
            return ResponseEntity.badRequest().build();
        }
        var report = reports.dashboard(range.from(), range.to().plusDays(1));
        byte[] bytes = DashboardCsv.render(range.from(), range.to(), report);
        return ResponseEntity.ok()
                .header(HttpHeaders.CONTENT_DISPOSITION,
                        "attachment; filename=smartstock-dashboard-" + range.from() + "-to-" + range.to() + ".csv")
                .contentType(MediaType.parseMediaType("text/csv; charset=UTF-8"))
                .body(bytes);
    }

    private static DateRange resolveRange(String from, String to, String revenueFrom, String revenueTo,
                                          LocalDate date, String preset, LocalDate today) {
        if (from != null || to != null) {
            return new DateRange(parseDate(from), parseDate(to));
        }

        DateRange quickRange = switch (preset) {
            case "today" -> new DateRange(today, today);
            case "yesterday" -> new DateRange(today.minusDays(1), today.minusDays(1));
            case "last7" -> new DateRange(today.minusDays(6), today);
            case "month" -> monthToDate(today);
            case "last3months" -> new DateRange(today.minusMonths(2).withDayOfMonth(1), today);
            case "last6months" -> new DateRange(today.minusMonths(5).withDayOfMonth(1), today);
            // Continue serving bookmarked presets from the previous dashboard.
            case "last30" -> new DateRange(today.minusDays(29), today);
            case "quarter" -> new DateRange(today.withDayOfMonth(1).withMonth((today.getMonthValue() - 1) / 3 * 3 + 1), today);
            case "ytd" -> new DateRange(today.withDayOfYear(1), today);
            default -> null;
        };
        if (quickRange != null) return quickRange;

        if (revenueFrom != null || revenueTo != null) {
            YearMonth first = parseRevenueMonth(revenueFrom);
            YearMonth last = parseRevenueMonth(revenueTo);
            if (ChronoUnit.MONTHS.between(first, last) >= 12) {
                throw new IllegalArgumentException("Choose up to 12 months.");
            }
            return new DateRange(first.atDay(1), last.atEndOfMonth());
        }

        if (date != null) {
            YearMonth month = YearMonth.from(date);
            return new DateRange(month.minusMonths(5).atDay(1), month.atEndOfMonth());
        }
        return monthToDate(today);
    }

    private static DateRange monthToDate(LocalDate today) {
        return new DateRange(today.withDayOfMonth(1), today);
    }

    private static String displayPreset(String preset) {
        return switch (preset) {
            case "" -> "month";
            case "today", "yesterday", "last7", "month", "last3months", "last6months" -> preset;
            default -> "";
        };
    }

    private static LocalDate parseDate(String value) {
        if (value == null || !value.matches("[0-9]{4}-[0-9]{2}-[0-9]{2}") || value.startsWith("0000")) {
            throw new DateTimeParseException("Invalid date", value == null ? "" : value, 0);
        }
        return LocalDate.parse(value);
    }

    private record DateRange(LocalDate from, LocalDate to) {
        private DateRange {
            if (from.isAfter(to)) throw new IllegalArgumentException("From must be on or before To.");
        }
    }

    private static YearMonth parseRevenueMonth(String value) {
        if (value == null || !value.matches("[0-9]{4}-[0-9]{2}") || value.startsWith("0000")) {
            throw new DateTimeParseException("Invalid month", value == null ? "" : value, 0);
        }
        return YearMonth.parse(value);
    }

    @PostMapping("/expenses")
    public String addExpense(
            @RequestParam String category,
            @RequestParam BigDecimal amount,
            @RequestParam String description,
            @RequestParam(required = false) @DateTimeFormat(iso = DateTimeFormat.ISO.DATE) LocalDate from,
            @RequestParam(required = false) @DateTimeFormat(iso = DateTimeFormat.ISO.DATE) LocalDate to,
            RedirectAttributes flash) {

        try {

            reports.addExpense(
                    category,
                    amount,
                    description
            );

            flash.addFlashAttribute(
                    "notice",
                    "Expense recorded"
            );

        } catch (IllegalArgumentException e) {

            flash.addFlashAttribute(
                    "error",
                    e.getMessage()
            );
        }

        if (from != null && to != null && !from.isAfter(to)) {
            flash.addAttribute("from", from);
            flash.addAttribute("to", to);
        }
        return "redirect:/dashboard";
    }
}
