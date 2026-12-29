package com.smartstock.controller;

import com.smartstock.model.*;
import com.smartstock.repository.StockLocationRepository;
import com.smartstock.service.IndependentStallService;
import com.smartstock.service.ProductService;
import jakarta.validation.Valid;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.http.HttpStatus;
import org.springframework.web.server.ResponseStatusException;
import org.springframework.stereotype.Controller;
import org.springframework.ui.Model;
import org.springframework.validation.BindingResult;
import org.springframework.web.bind.annotation.*;
import org.springframework.web.servlet.mvc.support.RedirectAttributes;

@Controller

public class IndependentStallController {
    private final IndependentStallService service;
    private final ProductService products;
    private final StockLocationRepository locations;

    public IndependentStallController(IndependentStallService service,
                                     ProductService products,
                                     StockLocationRepository locations) {
        this.service = service;
        this.products = products;
        this.locations = locations;
    }

    @GetMapping("/own-stalls")
    public String own(Model model) { return accounts(model, "own", "Own"); }

    @GetMapping("/other-stalls")
    public String other(Model model) { return accounts(model, "other", "Other"); }

    private String accounts(Model model, String group, String label) {
        loadDeliveryOptions(model);
        var accounts = service.stalls().stream()
                .filter(s -> group.equals(s.getStallOwnership())).toList();
        model.addAttribute("stalls", accounts);
        model.addAttribute("outstanding", accounts.stream().map(Customer::getBalance)
                .reduce(java.math.BigDecimal.ZERO, java.math.BigDecimal::add));
        model.addAttribute("deliveries", service.deliveries().stream()
                .filter(d -> group.equals(d.getCustomer().getStallOwnership())).toList());
        model.addAttribute("collections", service.collections().stream()
                .filter(c -> group.equals(c.getCustomer().getStallOwnership())).toList());
        var form = new IndependentStallForm();
        form.setOwnership(group);
        model.addAttribute("stallForm", form);
        model.addAttribute("deliveryForm", new IndependentDeliveryForm());
        model.addAttribute("stallPaymentForm", new IndependentPaymentForm());
        model.addAttribute("group", group);
        model.addAttribute("label", label);
        return "stalls";
    }

    @GetMapping("/independent-stalls")
    public String index(Model model) {
        model.addAttribute("stalls", service.stalls());
        model.addAttribute("deliveries", service.deliveries());
        model.addAttribute("collections", service.collections());
        model.addAttribute("outstanding", service.outstanding());
        return "independent-stalls";
    }

    @PostMapping("/independent-stalls/{id}/remove")
    public String removeStall(@PathVariable Long id, RedirectAttributes flash) {
        try {
            service.removeStall(id);
            flash.addFlashAttribute("notice", "Independent stall removed");
        } catch (IllegalArgumentException ex) {
            flash.addFlashAttribute("error", ex.getMessage());
        } catch (DataIntegrityViolationException ex) {
            flash.addFlashAttribute("error", "Cannot remove a stall referenced by existing records.");
        }
        return "redirect:/independent-stalls";
    }

    private String back(String origin) {
        return switch (origin) {
            case "own" -> "redirect:/own-stalls";
            case "other" -> "redirect:/other-stalls";
            default -> "redirect:/independent-stalls";
        };
    }

    @GetMapping("/independent-stalls/new")
    public String newStall(Model model) {
        model.addAttribute("stallForm", new IndependentStallForm());
        return "independent-stall-form";
    }

    @PostMapping("/independent-stalls/save")
    public String saveStall(@Valid @ModelAttribute("stallForm") IndependentStallForm form,
                           BindingResult errors, Model model, RedirectAttributes flash,
                              @RequestParam(defaultValue = "") String origin) {
        if (errors.hasErrors()) return "independent-stall-form";
        try {
            service.register(form);
            flash.addFlashAttribute("notice", "Independent stall registered");
            return back(origin);
        } catch (IllegalArgumentException | DataIntegrityViolationException ex) {
            model.addAttribute("error", "Unable to register stall. Check the contact identifier is unique.");
            return "independent-stall-form";
        }
    }

    @GetMapping("/independent-stalls/{id}/edit")
    public String editStall(@PathVariable Long id, Model model) {
        Customer stall;
        try {
            stall = service.stall(id);
        } catch (IllegalArgumentException ex) {
            throw new ResponseStatusException(HttpStatus.NOT_FOUND, "Independent stall not found");
        }
        IndependentStallForm form = new IndependentStallForm();
        form.setOwnership(stall.getStallOwnership());
        form.setName(stall.getStallOwnership().isEmpty() ? stall.getName()
                : stall.getName().substring(stall.getName().indexOf(' ') + 1));
        form.setPhone(stall.getPhone());
        model.addAttribute("stallId", stall.getId());
        model.addAttribute("balance", stall.getBalance());
        model.addAttribute("stallForm", form);
        return "independent-stall-edit";
    }

    @PostMapping("/independent-stalls/{id}/update")
    public String updateStall(@PathVariable Long id,
                              @Valid @ModelAttribute("stallForm") IndependentStallForm form,
                              BindingResult errors, Model model, RedirectAttributes flash,
                              @RequestParam(defaultValue = "") String origin) {
        Customer stall;
        try {
            stall = service.stall(id);
        } catch (IllegalArgumentException ex) {
            throw new ResponseStatusException(HttpStatus.NOT_FOUND, "Independent stall not found");
        }
        model.addAttribute("stallId", id);
        model.addAttribute("balance", stall.getBalance());
        if (errors.hasErrors()) {
            return "independent-stall-edit";
        }
        try {
            service.updateStall(id, form);
            flash.addFlashAttribute("notice", "Independent stall information updated");
            return back(origin);
        } catch (IllegalArgumentException ex) {
            model.addAttribute("error", ex.getMessage());
        } catch (DataIntegrityViolationException ex) {
            model.addAttribute("error", "Contact / account identifier is already in use.");
        }
        return "independent-stall-edit";
    }

    @GetMapping("/independent-stalls/deliveries/new")
    public String newDelivery(Model model) {
        model.addAttribute("deliveryForm", new IndependentDeliveryForm());
        loadDeliveryOptions(model);
        return "independent-delivery-form";
    }

    @PostMapping("/independent-stalls/deliveries/save")
    public String saveDelivery(@Valid @ModelAttribute("deliveryForm") IndependentDeliveryForm form,
                               BindingResult errors, Model model, RedirectAttributes flash,
                              @RequestParam(defaultValue = "") String origin) {
        if (errors.hasErrors()) {
            loadDeliveryOptions(model);
            return "independent-delivery-form";
        }
        try {
            Sale sale = service.recordDelivery(form);
            flash.addFlashAttribute("notice", "Credit delivery recorded: " + sale.getDeliveryReference());
            return back(origin);
        } catch (IllegalArgumentException | IllegalStateException ex) {
            model.addAttribute("error", ex.getMessage());
        } catch (DataIntegrityViolationException ex) {
            model.addAttribute("error", "Database conflict. No delivery was recorded; check history and contact an administrator before retrying.");
        }
        loadDeliveryOptions(model);
        return "independent-delivery-form";
    }

    @GetMapping("/independent-stalls/payments/new")
    public String newPayment(Model model) {
        model.addAttribute("stallPaymentForm", new IndependentPaymentForm());
        model.addAttribute("stalls", service.stalls());
        return "independent-payment-form";
    }

    @PostMapping("/independent-stalls/payments/save")
    public String savePayment(@Valid @ModelAttribute("stallPaymentForm") IndependentPaymentForm form,
                              BindingResult errors, Model model, RedirectAttributes flash,
                              @RequestParam(defaultValue = "") String origin) {
        if (errors.hasErrors()) {
            model.addAttribute("stalls", service.stalls());
            return "independent-payment-form";
        }
        try {
            service.recordPayment(form);
            flash.addFlashAttribute("notice", "Payment recorded. Outstanding balance updated.");
            return back(origin);
        } catch (IllegalArgumentException | IllegalStateException ex) {
            model.addAttribute("error", ex.getMessage());
        } catch (DataIntegrityViolationException ex) {
            model.addAttribute("error", "Payment conflict. Verify the payment history before retrying.");
        }
        model.addAttribute("stalls", service.stalls());
        return "independent-payment-form";
    }

    private void loadDeliveryOptions(Model model) {
        model.addAttribute("stalls", service.stalls());
        model.addAttribute("products", products.findAll());
        model.addAttribute("locations", locations.findByActiveTrueOrderByNameAsc().stream()
                .filter(location -> !"LEGACY".equalsIgnoreCase(location.getCode()) &&
                        ("STORAGE".equalsIgnoreCase(location.getLocationType()) ||
                         "STALL".equalsIgnoreCase(location.getLocationType())))
                .toList());
    }
}
