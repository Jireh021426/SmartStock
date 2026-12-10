
package com.smartstock.controller;

import com.smartstock.config.NavigationModelAdvice.NavigationPermissions;
import com.smartstock.service.DashboardForecastService;
import com.smartstock.service.ReportService;

import jakarta.servlet.http.HttpSession;

import org.springframework.format.annotation.DateTimeFormat;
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

    private static final String SELECTED_DATE_KEY =
            "smartstock.dashboard.selectedDate";

    private final ReportService reports;
    private final DashboardForecastService forecasts;

    public ReportController(ReportService reports, DashboardForecastService forecasts) {
        this.reports = reports;
        this.forecasts = forecasts;
    }

    @GetMapping({"/", "/dashboard"})
    public String dashboard(
            @RequestParam(required = false)
            @DateTimeFormat(iso = DateTimeFormat.ISO.DATE)
            LocalDate date,
            @RequestParam(name = "revenueFrom", required = false) String revenueFrom,
            @RequestParam(name = "revenueTo", required = false) String revenueTo,
            @ModelAttribute("nav") NavigationPermissions permissions,
            Model model,
            HttpSession session) {

        LocalDate selectedDate = date;

        if (selectedDate != null) {

            // Remember the date selected by this user.
            session.setAttribute(
                    SELECTED_DATE_KEY,
                    selectedDate
            );

        } else {

            // Restore the previously selected date.
            Object savedDate = session.getAttribute(
                    SELECTED_DATE_KEY
            );

            if (savedDate instanceof LocalDate) {
                selectedDate = (LocalDate) savedDate;
            } else {
                selectedDate = LocalDate.now(ZoneId.of("Asia/Manila"));
            }
        }

        YearMonth lastMonth = YearMonth.from(selectedDate);
        YearMonth firstMonth = lastMonth.minusMonths(5);
        boolean customRevenueRange = false;
        if (revenueFrom != null || revenueTo != null) {
            try {
                YearMonth requestedFirst = parseRevenueMonth(revenueFrom);
                YearMonth requestedLast = parseRevenueMonth(revenueTo);
                long monthsBetween = ChronoUnit.MONTHS.between(requestedFirst, requestedLast);
                if (monthsBetween < 0 || monthsBetween >= 12) {
                    model.addAttribute("revenueRangeError", "Choose an end month on or after the start month, up to 12 months total.");
                } else {
                    firstMonth = requestedFirst;
                    lastMonth = requestedLast;
                    customRevenueRange = true;
                }
            } catch (DateTimeParseException e) {
                model.addAttribute("revenueRangeError", "Choose both a start month and an end month.");
            }
        }

        model.addAllAttributes(reports.monthly(selectedDate, firstMonth, lastMonth));
        model.addAttribute("revenueFrom", firstMonth);
        model.addAttribute("revenueTo", lastMonth);
        model.addAttribute("customRevenueRange", customRevenueRange);

        // Keep the date picker synchronized.
        model.addAttribute("date", selectedDate);
        if (permissions.isAdmin()) {
            model.addAttribute("forecast", forecasts.currentForecast());
        }

        return "dashboard";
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

        return "redirect:/dashboard";
    }
}
