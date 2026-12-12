package com.smartstock.controller;

import com.smartstock.repository.*;
import com.smartstock.service.StockLotService;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.format.annotation.DateTimeFormat;
import org.springframework.security.core.Authentication;
import org.springframework.stereotype.Controller;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.ui.Model;
import org.springframework.web.bind.annotation.*;
import org.springframework.web.servlet.mvc.support.RedirectAttributes;
import java.math.BigDecimal;
import java.time.LocalDate;
import java.time.ZoneId;

@Controller
@RequestMapping("/stock-lots")
public class StockLotController {
    private final StockLotEntryRepository entries;
    private final StockLocationRepository locations;
    private final ProductRepository products;
    private final StockLotService service;
    private final int warningAge;

    public StockLotController(StockLotEntryRepository entries, StockLocationRepository locations,
                              ProductRepository products, StockLotService service,
                              @Value("${smartstock.stock-lot-warning-days:3}") int warningAge) {
        this.entries = entries;
        this.locations = locations;
        this.products = products;
        this.service = service;
        this.warningAge = warningAge;
    }

    @GetMapping
    @Transactional(readOnly = true)
    public String index(@RequestParam(required = false) Long locationId,
                        @RequestParam(required = false) Long lotId,
                        @RequestParam(defaultValue = "0") int page, Model model) {
        var positions = entries.available().stream()
                .filter(p -> locationId == null || locationId.equals(p.getLocation().getId())).toList();
        model.addAttribute("positions", positions);
        var trackedValue = positions.stream().map(p -> p.getRemaining().multiply(p.getLot().getUnitCost()))
                .reduce(BigDecimal.ZERO, BigDecimal::add).setScale(2, java.math.RoundingMode.HALF_UP);
        model.addAttribute("trackedValue", trackedValue);
        model.addAttribute("selectedLocation", locationId);
        model.addAttribute("selectedLot", lotId);
        if (lotId != null) {
            model.addAttribute("ledger", entries.findByLotIdOrderByIdDesc(lotId,
                    org.springframework.data.domain.PageRequest.of(Math.max(0, page), 25)));
        }
        model.addAttribute("locations", locations.findByActiveTrueOrderByNameAsc());
        model.addAttribute("products", products.findAll());
        model.addAttribute("today", LocalDate.now(ZoneId.of("Asia/Manila")));
        model.addAttribute("warningAge", warningAge);
        return "stock-lots";
    }

    @PostMapping("/opening")
    public String opening(@RequestParam Long locationId, @RequestParam Long productId,
                          @RequestParam BigDecimal kg, @RequestParam BigDecimal cost,
                          @RequestParam @DateTimeFormat(iso = DateTimeFormat.ISO.DATE) LocalDate received,
                          @RequestParam(required = false) @DateTimeFormat(iso = DateTimeFormat.ISO.DATE) LocalDate expiration,
                          @RequestParam String evidence, Authentication auth, RedirectAttributes redirect) {
        try {
            service.reconcileOpening(locationId, productId, kg, cost, received, expiration, evidence, auth.getName());
            redirect.addFlashAttribute("notice", "Opening lot reconciled.");
        } catch (IllegalArgumentException | IllegalStateException ex) {
            redirect.addFlashAttribute("error", ex.getMessage());
        }
        return "redirect:/stock-lots";
    }
}
