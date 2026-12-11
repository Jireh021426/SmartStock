
package com.smartstock.controller;

import com.smartstock.model.StockLocationForm;
import com.smartstock.service.StockLocationService;
import com.smartstock.service.InventoryReconciliationService;
import com.smartstock.service.LocationBalanceHistory;
import com.smartstock.repository.ProductRepository;
import com.smartstock.model.StockLocation;

import jakarta.validation.Valid;

import org.springframework.security.core.Authentication;
import org.springframework.format.annotation.DateTimeFormat;
import org.springframework.http.*;
import org.springframework.stereotype.Controller;
import org.springframework.ui.Model;
import org.springframework.validation.BindingResult;
import org.springframework.web.bind.annotation.*;
import org.springframework.web.servlet.mvc.support.RedirectAttributes;
import org.springframework.web.server.ResponseStatusException;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.time.ZonedDateTime;
import java.util.Comparator;
import java.util.List;
import java.util.stream.Collectors;

@Controller
@RequestMapping("/locations")
public class StockLocationController {

    private final StockLocationService locations;
    private final InventoryReconciliationService reconciliation;
    private final LocationBalanceHistory balances;
    private final ProductRepository products;

    public StockLocationController(
            StockLocationService locations,
            InventoryReconciliationService reconciliation,
            LocationBalanceHistory balances,
            ProductRepository products) {

        this.locations = locations;
        this.reconciliation = reconciliation;
        this.balances = balances;
        this.products = products;
    }

    public record LocationStat(StockLocation location, BigDecimal total,
                               List<InventoryReconciliationService.LocationBalance> products) {}

    @org.springframework.beans.factory.annotation.Autowired
    private com.smartstock.service.IndependentStallService independentStalls;

    @GetMapping
    public String index(Model model, Authentication authentication,
                        @RequestParam(required = false) Long history,
                        @RequestParam(required = false) @DateTimeFormat(iso = DateTimeFormat.ISO.DATE) LocalDate from,
                        @RequestParam(required = false) @DateTimeFormat(iso = DateTimeFormat.ISO.DATE) LocalDate to,
                        @RequestParam(required = false) Long productId,
                        @RequestParam(defaultValue = "") String tab,
                        @RequestParam(defaultValue = "true") boolean excludeLegacy,
                        @RequestParam(defaultValue = "last7") String range) {

        boolean isAdmin = authentication != null
                && authentication.getAuthorities()
                .stream()
                .anyMatch(authority ->
                        "ROLE_ADMIN".equals(authority.getAuthority()));

        model.addAttribute("isAdmin", isAdmin);
        boolean canViewStalls = authentication != null && authentication.getAuthorities().stream()
                .anyMatch(a -> "ROLE_ADMIN".equals(a.getAuthority()) || "ROLE_MANAGER".equals(a.getAuthority()));
        model.addAttribute("canViewIndependentStalls", canViewStalls);
        model.addAttribute("independentStalls", canViewStalls ? independentStalls.stalls() : List.of());

        var allLocations = locations.findAll();
        var report = reconciliation.generate(excludeLegacy);
        var now = ZonedDateTime.now(LocationBalanceHistory.MANILA);
        model.addAttribute("locations", allLocations);
        model.addAttribute("reconciliation", report);
        var byLocation = report.balances().stream().collect(
                Collectors.groupingBy(InventoryReconciliationService.LocationBalance::locationId));
        model.addAttribute("locationsWithStock", report.balances().stream()
                .filter(item -> item.stockKg().signum() != 0)
                .map(InventoryReconciliationService.LocationBalance::locationId).collect(Collectors.toSet()));
        var allStats = allLocations.stream().map(location -> {
            var items = byLocation.getOrDefault(location.getId(), List.of());
            return new LocationStat(location, items.stream().map(InventoryReconciliationService.LocationBalance::stockKg)
                    .reduce(BigDecimal.ZERO, BigDecimal::add), items);
        }).toList();
        model.addAttribute("locationStockTotals", allStats.stream().collect(
                Collectors.toMap(stat -> stat.location().getId(), LocationStat::total)));
        var stats = allStats.stream().filter(stat -> isLegacy(stat.location())
                ? stat.products().stream().anyMatch(item -> item.stockKg().signum() != 0)
                : stat.location().isActive())
                .sorted(Comparator.comparingInt((LocationStat stat) -> displayOrder(stat.location()))
                        .thenComparing(stat -> stat.location().getName(), String.CASE_INSENSITIVE_ORDER)
                        .thenComparing(stat -> stat.location().getId()))
                .toList();
        model.addAttribute("locationStats", stats);
        model.addAttribute("balanceDate", now.toLocalDate());
        model.addAttribute("staleCountBefore", now.toLocalDateTime().minusDays(7));
        String selectedTab = history != null ? "history" : switch (tab) {
            case "history", "manage", "reconciliation" -> tab;
            default -> "overview";
        };
        model.addAttribute("locationTab", selectedTab);
        model.addAttribute("excludeLegacy", excludeLegacy);
        if (history == null && "history".equals(selectedTab) && !stats.isEmpty()) {
            history = stats.getFirst().location().getId();
        }
        if (history != null) {
            var selection = dates(from, to, range, now.toLocalDate());
            model.addAttribute("historyLocation", historyLocation(history));
            requireProduct(productId);
            model.addAttribute("historyProducts", products.findAll());
            model.addAttribute("historyProductId", productId);
            model.addAttribute("historyRange", selection.preset());
            model.addAttribute("historyFrom", selection.from());
            model.addAttribute("historyTo", selection.to());
            model.addAttribute("historyToday", now.toLocalDate());
            var days = balances.read(history, productId, selection.from(), selection.to()).reversed();
            model.addAttribute("historyDays", days);
            model.addAttribute("historyHasMovements", days.stream().anyMatch(day -> day.stockIn().signum() != 0
                    || day.sold().signum() != 0 || day.otherOut().signum() != 0));
            model.addAttribute("historyChangedByCount", days.stream().anyMatch(LocationBalanceHistory.Day::snapshotMismatch));
        }

        return "locations";
    }

    private static boolean isLegacy(StockLocation location) {
        return "LEGACY".equalsIgnoreCase(location.getCode());
    }

    private static int displayOrder(StockLocation location) {
        if (isLegacy(location)) return 3;
        if ("STALL".equals(location.getLocationType())) return 0;
        return "Main Storage".equalsIgnoreCase(location.getName()) ? 2 : 1;
    }

    @GetMapping("/{id}/balance-history")
    @ResponseBody
    public ResponseEntity<?> balanceHistory(
            @PathVariable Long id,
            @RequestParam(required = false) @DateTimeFormat(iso = DateTimeFormat.ISO.DATE) LocalDate from,
            @RequestParam(required = false) @DateTimeFormat(iso = DateTimeFormat.ISO.DATE) LocalDate to,
            @RequestParam(required = false) Long productId,
            @RequestParam(defaultValue = "json") String format) {
        historyLocation(id);
        requireProduct(productId);
        var range = dates(from, to, "last7", LocalDate.now(LocationBalanceHistory.MANILA));
        var days = balances.read(id, productId, range.from(), range.to());
        if (!"csv".equals(format)) return ResponseEntity.ok(days);
        var csv = new StringBuilder("Date,Opening (kg),Stock in (kg),Sold (kg),Other out (kg),Closing (kg),Snapshot mismatch\r\n");
        for (var day : days.reversed()) {
            csv.append(day.date()).append(',').append(day.opening().toPlainString()).append(',')
                    .append(day.stockIn().toPlainString()).append(',').append(day.sold().toPlainString()).append(',')
                    .append(day.otherOut().toPlainString()).append(',').append(day.closing().toPlainString()).append(',')
                    .append(day.snapshotMismatch()).append("\r\n");
        }
        return ResponseEntity.ok().header(HttpHeaders.CONTENT_DISPOSITION, "attachment; filename=\"balance-history.csv\"")
                .contentType(MediaType.parseMediaType("text/csv;charset=UTF-8")).body(csv.toString());
    }

    private StockLocation historyLocation(Long id) {
        try {
            return locations.findById(id);
        } catch (IllegalArgumentException ex) {
            throw new ResponseStatusException(HttpStatus.NOT_FOUND, "Stock location not found");
        }
    }

    private void requireProduct(Long id) {
        if (id != null && !products.existsById(id)) {
            throw new ResponseStatusException(HttpStatus.NOT_FOUND, "Product not found");
        }
    }

    private record DateRange(LocalDate from, LocalDate to, String preset) {}

    private static DateRange dates(LocalDate from, LocalDate to, String range, LocalDate today) {
        if (from != null || to != null || "custom".equals(range)) {
            if (from == null || to == null || from.isAfter(to) || to.isAfter(today)
                    || from.isBefore(to.minusYears(10))) {
                throw new ResponseStatusException(HttpStatus.BAD_REQUEST,
                        "Choose an ordered date range of up to ten years ending no later than today.");
            }
            return new DateRange(from, to, "custom");
        }
        return switch (range) {
            case "last30" -> new DateRange(today.minusDays(29), today, range);
            case "month" -> new DateRange(today.withDayOfMonth(1), today, range);
            default -> new DateRange(today.minusDays(6), today, "last7");
        };
    }

    @GetMapping("/new")
    public String newLocation(Model model) {

        model.addAttribute(
                "locationForm",
                new StockLocationForm());

        model.addAttribute("editing", false);

        return "location-form";
    }

    @PostMapping("/save")
    public String save(
            @Valid @ModelAttribute("locationForm")
            StockLocationForm form,
            BindingResult errors,
            Model model,
            RedirectAttributes redirect) {

        if (errors.hasErrors()) {
            model.addAttribute("editing", false);
            return "location-form";
        }

        try {

            locations.create(form);

            redirect.addFlashAttribute(
                    "success",
                    "Stock location created successfully");

            return "redirect:/locations";

        } catch (IllegalArgumentException ex) {

            model.addAttribute("error", ex.getMessage());
            model.addAttribute("editing", false);

            return "location-form";
        }
    }

    @GetMapping("/{id}/edit")
    public String edit(
            @PathVariable Long id,
            Model model) {

        model.addAttribute(
                "locationForm",
                locations.toForm(id));

        model.addAttribute("editing", true);
        model.addAttribute("locationId", id);

        return "location-form";
    }

    @PostMapping("/{id}/save")
    public String update(
            @PathVariable Long id,
            @Valid @ModelAttribute("locationForm")
            StockLocationForm form,
            BindingResult errors,
            Model model,
            RedirectAttributes redirect) {

        if (errors.hasErrors()) {

            model.addAttribute("editing", true);
            model.addAttribute("locationId", id);

            return "location-form";
        }

        try {

            locations.update(id, form);

            redirect.addFlashAttribute(
                    "success",
                    "Stock location updated successfully");

            return "redirect:/locations";

        } catch (IllegalArgumentException ex) {

            model.addAttribute("error", ex.getMessage());
            model.addAttribute("editing", true);
            model.addAttribute("locationId", id);

            return "location-form";
        }
    }

    @PostMapping("/{id}/deactivate")
    public String deactivate(
            @PathVariable Long id,
            RedirectAttributes redirect) {

        try {

            locations.deactivate(id);

            redirect.addFlashAttribute(
                    "success",
                    "Stock location deactivated");

        } catch (IllegalArgumentException ex) {

            redirect.addFlashAttribute(
                    "error",
                    ex.getMessage());
        }

        return "redirect:/locations";
    }

    @PostMapping("/{id}/activate")
    public String activate(
            @PathVariable Long id,
            RedirectAttributes redirect) {

        try {

            locations.activate(id);

            redirect.addFlashAttribute(
                    "success",
                    "Stock location activated");

        } catch (IllegalArgumentException ex) {

            redirect.addFlashAttribute(
                    "error",
                    ex.getMessage());
        }

        return "redirect:/locations";
    }
}
