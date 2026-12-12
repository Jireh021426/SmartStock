package com.smartstock.controller;

import com.smartstock.model.InventoryLossRequest.Cause;
import com.smartstock.repository.*;
import com.smartstock.service.InventoryLossService;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.format.annotation.DateTimeFormat;
import org.springframework.security.core.Authentication;
import org.springframework.stereotype.Controller;
import org.springframework.ui.Model;
import org.springframework.web.bind.annotation.*;
import org.springframework.web.servlet.mvc.support.RedirectAttributes;
import java.math.BigDecimal;
import java.time.LocalDate;
import java.time.ZoneId;
import java.util.UUID;

@Controller
@RequestMapping("/inventory-loss")
public class InventoryLossController {
    private final InventoryLossService service;
    private final InventoryLossRequestRepository requests;
    private final ProductRepository products;
    private final StockLocationRepository locations;

    public InventoryLossController(InventoryLossService service, InventoryLossRequestRepository requests,
                                   ProductRepository products, StockLocationRepository locations) {
        this.service = service;
        this.requests = requests;
        this.products = products;
        this.locations = locations;
    }

    @GetMapping
    public String index(Model model, Authentication auth) {
        model.addAttribute("requests", requests.findAllByOrderByIdDesc());
        model.addAttribute("products", products.findAll());
        model.addAttribute("locations", locations.findByActiveTrueOrderByNameAsc());
        model.addAttribute("requestId", UUID.randomUUID());
        model.addAttribute("causes", Cause.values());
        model.addAttribute("today", LocalDate.now(ZoneId.of("Asia/Manila")));
        model.addAttribute("actor", auth.getName());
        model.addAttribute("reviewer", auth.getAuthorities().stream()
                .anyMatch(a -> a.getAuthority().equals("ROLE_MANAGER") || a.getAuthority().equals("ROLE_ADMIN")));
        return "inventory-loss";
    }

    @PostMapping("/submit")
    public String submit(@RequestParam UUID requestId, @RequestParam Long productId, @RequestParam Long locationId,
                         @RequestParam(required = false) Long lotId, @RequestParam(required = false) Long auditId,
                         @RequestParam Cause cause, @RequestParam BigDecimal kg,
                         @RequestParam @DateTimeFormat(iso = DateTimeFormat.ISO.DATE) LocalDate date,
                         @RequestParam String reason, Authentication auth, RedirectAttributes redirect) {
        return post(redirect, () -> service.submit(requestId, productId, locationId, lotId, auditId,
                cause, kg, date, reason, auth.getName()), "Adjustment submitted for independent review.");
    }

    @PostMapping("/review")
    public String review(@RequestParam Long id, @RequestParam boolean approve, @RequestParam String note,
                         Authentication auth, RedirectAttributes redirect) {
        return post(redirect, () -> service.review(id, approve, note, auth.getName()), "Review recorded.");
    }

    private static String post(RedirectAttributes redirect, Runnable action, String notice) {
        try {
            action.run();
            redirect.addFlashAttribute("notice", notice);
        } catch (IllegalArgumentException | IllegalStateException ex) {
            redirect.addFlashAttribute("error", ex.getMessage());
        } catch (DataIntegrityViolationException ex) {
            redirect.addFlashAttribute("error", "The adjustment conflicts with an existing record.");
        }
        return "redirect:/inventory-loss";
    }
}
