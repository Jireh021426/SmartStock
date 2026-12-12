
package com.smartstock.controller;

import com.smartstock.model.Employee;
import com.smartstock.model.EmployeeRole;
import com.smartstock.model.PhysicalStockAudit;
import com.smartstock.repository.EmployeeRepository;
import com.smartstock.repository.ProductRepository;
import com.smartstock.repository.StockLocationRepository;
import com.smartstock.service.PhysicalStockAuditService;

import org.springframework.security.core.Authentication;
import org.springframework.stereotype.Controller;
import org.springframework.ui.Model;
import org.springframework.web.bind.annotation.*;
import org.springframework.web.servlet.mvc.support.RedirectAttributes;

import java.math.BigDecimal;
import java.util.Locale;

@Controller
@RequestMapping("/audits")
public class PhysicalStockAuditController {

    private final PhysicalStockAuditService audits;
    private final ProductRepository products;
    private final StockLocationRepository locations;
    private final EmployeeRepository employees;

    public PhysicalStockAuditController(
            PhysicalStockAuditService audits,
            ProductRepository products,
            StockLocationRepository locations,
            EmployeeRepository employees) {

        this.audits = audits;
        this.products = products;
        this.locations = locations;
        this.employees = employees;
    }

    public record AuditBatch(java.util.List<PhysicalStockAudit> lines, BigDecimal shortages,
                             BigDecimal excesses, BigDecimal estimatedImpact, BigDecimal postedLoss) {
        static AuditBatch summarize(java.util.List<PhysicalStockAudit> lines) {
            BigDecimal shortages = lines.stream().filter(a -> a.getVarianceKg().signum() < 0)
                    .map(a -> a.getVarianceKg().abs()).reduce(BigDecimal.ZERO, BigDecimal::add);
            BigDecimal excesses = lines.stream().filter(a -> a.getVarianceKg().signum() > 0)
                    .map(PhysicalStockAudit::getVarianceKg).reduce(BigDecimal.ZERO, BigDecimal::add);
            BigDecimal estimate = lines.stream().map(PhysicalStockAudit::getEstimatedShortageCost)
                    .filter(java.util.Objects::nonNull).reduce(BigDecimal.ZERO, BigDecimal::add);
            BigDecimal posted = lines.stream().map(PhysicalStockAudit::getPostedLoss)
                    .filter(java.util.Objects::nonNull).reduce(BigDecimal.ZERO, BigDecimal::add);
            return new AuditBatch(lines, shortages, excesses, estimate, posted);
        }
    }

    @GetMapping
    public String index(Authentication auth, Model model) {

        Employee employee = employees.findByUsername(
                auth.getName().toLowerCase(Locale.ROOT))
                .orElse(null);

        boolean active = employee != null && employee.isActive();

        boolean isAuditor = active
                && employee.getRole() == EmployeeRole.AUDITOR;

        boolean isManager = active
                && (employee.getRole() == EmployeeRole.MANAGER
                || employee.getRole() == EmployeeRole.ADMIN);

        model.addAttribute("isAuditor", isAuditor);
        model.addAttribute("batchRequestId", java.util.UUID.randomUUID());
        model.addAttribute("isManager", isManager);
        model.addAttribute("products", products.findAll());
        model.addAttribute(
                "locations",
                locations.findByActiveTrueOrderByNameAsc());
        var history = audits.history();
        model.addAttribute("audits", isManager ? history : history.stream()
                .filter(row -> employee != null && row.getAuditor().getId().equals(employee.getId()))
                .toList());
        if (isManager) {
            model.addAttribute("batches", history.stream().filter(row -> row.getBatchReference() != null)
                    .collect(java.util.stream.Collectors.groupingBy(PhysicalStockAudit::getBatchReference,
                            java.util.LinkedHashMap::new, java.util.stream.Collectors.collectingAndThen(
                                    java.util.stream.Collectors.toList(), AuditBatch::summarize))));
        }
        model.addAttribute(
                "pendingStatus", PhysicalStockAudit.Status.PENDING);

        return "audits";
    }

    @PostMapping("/count")
    public String count(
            Authentication auth,
            @RequestParam Long productId,
            @RequestParam Long locationId,
            @RequestParam BigDecimal countedKg,
            @RequestParam String note,
            RedirectAttributes redirect) {

        try {
            Long id = audits.count(
                    auth.getName(),
                    productId,
                    locationId,
                    countedKg,
                    note);

            redirect.addFlashAttribute(
                    "notice",
                    "Physical audit #" + id +
                    " submitted for manager review.");

        } catch (IllegalArgumentException |
                 IllegalStateException ex) {
            redirect.addFlashAttribute("error", ex.getMessage());
        }

        return "redirect:/audits";
    }

    @PostMapping("/batch-count")
    public String batchCount(Authentication auth, @RequestParam Long locationId,
            @RequestParam java.util.List<Long> productId,
            @RequestParam java.util.List<BigDecimal> countedKg,
            @RequestParam String note, @RequestParam java.util.UUID requestId, RedirectAttributes redirect) {
        try {
            int total = audits.countBatch(auth.getName(), locationId, productId, countedKg, note, requestId);
            redirect.addFlashAttribute("notice", total + " physical counts submitted for manager review.");
        } catch (org.springframework.dao.DataIntegrityViolationException ex) {
            redirect.addFlashAttribute("error", "This batch conflicts with a submitted count.");
        } catch (IllegalArgumentException | IllegalStateException ex) {
            redirect.addFlashAttribute("error", ex.getMessage());
        }
        return "redirect:/audits";
    }

    @PostMapping("/batch-review")
    public String reviewBatch(Authentication auth, @RequestParam String reference,
                              @RequestParam String decision, @RequestParam String note,
                              RedirectAttributes redirect) {
        try {
            if (!decision.equals("APPROVE") && !decision.equals("REJECT")) {
                throw new IllegalArgumentException("Invalid decision.");
            }
            int count = audits.reviewBatch(auth.getName(), reference, decision.equals("APPROVE"), note);
            redirect.addFlashAttribute("notice", count + " counts reviewed.");
        } catch (IllegalArgumentException | IllegalStateException ex) {
            redirect.addFlashAttribute("error", ex.getMessage());
        }
        return "redirect:/audits";
    }

    @PostMapping("/review")
    public String review(
            Authentication auth,
            @RequestParam Long auditId,
            @RequestParam String decision,
            @RequestParam String note,
            RedirectAttributes redirect) {

        try {
            if (!decision.equals("APPROVE")
                    && !decision.equals("REJECT")) {
                throw new IllegalArgumentException("Invalid decision.");
            }

            boolean approve = decision.equals("APPROVE");

            audits.review(
                    auth.getName(),
                    auditId,
                    approve,
                    note);

            redirect.addFlashAttribute(
                    "notice",
                    "Physical audit #" + auditId +
                    (approve ? " approved." : " rejected."));

        } catch (IllegalArgumentException |
                 IllegalStateException ex) {
            redirect.addFlashAttribute("error", ex.getMessage());
        }

        return "redirect:/audits";
    }
}
