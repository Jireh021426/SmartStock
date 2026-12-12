package com.smartstock.controller;

import com.smartstock.model.StockMovement;
import com.smartstock.model.SupplierPayable;
import com.smartstock.model.SupplierSettlement;
import com.smartstock.repository.*;
import com.smartstock.service.SupplierPayableService;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.format.annotation.DateTimeFormat;
import org.springframework.http.ResponseEntity;
import org.springframework.security.core.Authentication;
import org.springframework.stereotype.Controller;
import org.springframework.ui.Model;
import org.springframework.web.bind.annotation.*;
import org.springframework.web.servlet.mvc.support.RedirectAttributes;
import java.math.BigDecimal;
import java.time.LocalDate;
import java.time.YearMonth;
import java.time.ZoneId;
import java.time.temporal.ChronoUnit;
import java.util.List;

@Controller
@RequestMapping("/supplier-payables")
public class SupplierPayableController {
    private final SupplierPayableService service;
    private final SupplierPayableRepository payables;
    private final SupplierSettlementRepository payments;
    private final SupplierRepository suppliers;
    private final StockMovementRepository movements;
    private final RemittanceAllocationRepository allocations;

    public SupplierPayableController(SupplierPayableService service, SupplierPayableRepository payables,
                                     SupplierSettlementRepository payments, SupplierRepository suppliers,
                                     StockMovementRepository movements, RemittanceAllocationRepository allocations) {
        this.service = service;
        this.payables = payables;
        this.payments = payments;
        this.suppliers = suppliers;
        this.movements = movements;
        this.allocations = allocations;
    }

    public record Line(SupplierPayable payable, BigDecimal closing, long daysOverdue) {
        String agingGroup() {
            if (daysOverdue == 0) return "Current";
            if (daysOverdue <= 30) return "1?30 days";
            if (daysOverdue <= 60) return "31?60 days";
            if (daysOverdue <= 90) return "61?90 days";
            return "Over 90 days";
        }
    }

    public record SupplierActivity(String supplier, long deliveries, BigDecimal kilograms, BigDecimal cost) {}

    private List<SupplierActivity> supplierActivity(List<StockMovement> purchases) {
        return purchases.stream().collect(java.util.stream.Collectors.groupingBy(m -> m.getSupplier().getName(),
                java.util.TreeMap::new, java.util.stream.Collectors.toList())).entrySet().stream()
                .map(group -> new SupplierActivity(group.getKey(), group.getValue().stream()
                        .map(StockMovement::getDeliveryReceiptNumber).filter(java.util.Objects::nonNull).distinct().count(),
                        group.getValue().stream().map(StockMovement::getWeightKg).reduce(BigDecimal.ZERO, BigDecimal::add),
                        group.getValue().stream().map(StockMovement::getTotalPurchaseCost)
                                .filter(java.util.Objects::nonNull).reduce(BigDecimal.ZERO, BigDecimal::add)))
                .toList();
    }
    private record Statement(List<Line> lines, List<SupplierSettlement> payments, BigDecimal opening,
                             BigDecimal newPurchases, BigDecimal paid, BigDecimal closing) {}

    @GetMapping
    public String index(@RequestParam(required = false) Long supplierId,
                        @RequestParam(required = false) YearMonth month, Model model) {
        YearMonth period = month == null ? YearMonth.from(today()) : month;
        Statement statement = statement(supplierId, period);
        model.addAttribute("suppliers", suppliers.findAllByOrderByNameAscIdAsc());
        model.addAttribute("supplierId", supplierId);
        model.addAttribute("month", period);
        model.addAttribute("lines", statement.lines());
        model.addAttribute("settlements", statement.payments());
        model.addAttribute("reserves", allocations.findAllByOrderByBusinessDateDescIdDesc().stream()
                .filter(a -> a.getRemainingReserve().signum() > 0).toList());
        model.addAttribute("opening", statement.opening());
        model.addAttribute("newPurchases", statement.newPurchases());
        model.addAttribute("paid", statement.paid());
        model.addAttribute("closing", statement.closing());
        model.addAttribute("today", today());
        var aging = new java.util.LinkedHashMap<String, BigDecimal>();
        for (String bucket : List.of("Current", "1?30 days", "31?60 days", "61?90 days", "Over 90 days")) {
            aging.put(bucket, BigDecimal.ZERO.setScale(2));
        }
        statement.lines().forEach(line -> aging.merge(line.agingGroup(), line.closing(), BigDecimal::add));
        model.addAttribute("aging", aging);
        var purchases = movements.findAllByOrderByRecordedAtDescIdDesc().stream()
                .filter(m -> m.getSupplier() != null && (supplierId == null || supplierId.equals(m.getSupplier().getId())))
                .filter(m -> YearMonth.from(m.getBusinessDate()).equals(period))
                .sorted(java.util.Comparator.comparing((StockMovement m) -> m.getProduct().getName())
                        .thenComparing(StockMovement::getBusinessDate)).toList();
        model.addAttribute("purchases", purchases);
        model.addAttribute("supplierActivity", supplierActivity(purchases));
        return "supplier-payables";
    }

    @GetMapping("/statement.csv")
    public ResponseEntity<String> csv(@RequestParam(required = false) Long supplierId, @RequestParam YearMonth month) {
        Statement statement = statement(supplierId, month);
        StringBuilder csv = new StringBuilder("Kind,Supplier,Reference,Date,Due date,Amount,Closing balance,Days overdue\n");
        for (Line row : statement.lines()) {
            SupplierPayable p = row.payable();
            csv.append("Obligation,").append(cell(p.getSupplier().getName())).append(',').append(cell(p.getInvoice()))
                    .append(',').append(p.getInvoiceDate()).append(',').append(p.getDueDate()).append(',')
                    .append(p.getAmount()).append(',').append(row.closing()).append(',').append(row.daysOverdue()).append('\n');
        }
        for (SupplierSettlement p : statement.payments()) {
            csv.append("Payment,").append(cell(p.getPayable().getSupplier().getName())).append(',')
                    .append(cell(p.getPaymentReference())).append(',').append(p.getPaymentDate())
                    .append(",,").append(p.getAmount()).append(",,\n");
        }
        return ResponseEntity.ok().header("Content-Type", "text/csv; charset=UTF-8")
                .header("Content-Disposition", "attachment; filename=supplier-statement-" + month + ".csv")
                .body(csv.toString());
    }

    @PostMapping("/terms")
    public String terms(@RequestParam Long supplierId, @RequestParam int days, RedirectAttributes redirect) {
        return write(redirect, () -> service.changeTerms(supplierId, days), "Supplier terms updated.");
    }

    @PostMapping("/opening")
    public String opening(@RequestParam Long supplierId, @RequestParam String delivery, @RequestParam String invoice,
                          @RequestParam @DateTimeFormat(iso = DateTimeFormat.ISO.DATE) LocalDate date,
                          @RequestParam @DateTimeFormat(iso = DateTimeFormat.ISO.DATE) LocalDate due,
                          @RequestParam BigDecimal amount, @RequestParam String evidence, Authentication auth,
                          RedirectAttributes redirect) {
        return write(redirect, () -> service.reconcile(supplierId, delivery, invoice, date, due, amount,
                evidence, auth.getName()), "Documented supplier balance recorded.");
    }

    @PostMapping("/settle")
    public String settle(@RequestParam Long payableId, @RequestParam String reference,
                         @RequestParam @DateTimeFormat(iso = DateTimeFormat.ISO.DATE) LocalDate date,
                         @RequestParam BigDecimal amount, @RequestParam(required = false) Long reserveId,
                         Authentication auth, RedirectAttributes redirect) {
        return write(redirect, () -> service.settle(payableId, reference, date, amount, auth.getName(), reserveId),
                "Supplier payment posted.");
    }

    private Statement statement(Long supplierId, YearMonth month) {
        LocalDate first = month.atDay(1);
        LocalDate last = month.atEndOfMonth().isBefore(today()) ? month.atEndOfMonth() : today();
        var obligations = payables.findAllByOrderByDueDateAscIdAsc().stream()
                .filter(p -> supplierId == null || supplierId.equals(p.getSupplier().getId()))
                .filter(p -> !p.getInvoiceDate().isAfter(last)).toList();
        var recorded = payments.findAllByOrderByPaymentDateDesc().stream()
                .filter(p -> supplierId == null || supplierId.equals(p.getPayable().getSupplier().getId()))
                .filter(p -> !p.getPaymentDate().isAfter(last)).toList();
        var byPayable = recorded.stream().collect(java.util.stream.Collectors.groupingBy(p -> p.getPayable().getId()));
        var currentPayments = recorded.stream().filter(p -> !p.getPaymentDate().isBefore(first)).toList();
        var lines = obligations.stream().map(p -> {
            BigDecimal closing = p.getAmount().subtract(sum(byPayable.getOrDefault(p.getId(), List.of())));
            long overdue = closing.signum() > 0 ? Math.max(0, ChronoUnit.DAYS.between(p.getDueDate(), last)) : 0;
            return new Line(p, closing, overdue);
        }).toList();
        BigDecimal purchased = obligations.stream().filter(p -> !p.getInvoiceDate().isBefore(first))
                .map(SupplierPayable::getAmount).reduce(BigDecimal.ZERO, BigDecimal::add);
        BigDecimal closing = lines.stream().map(Line::closing).reduce(BigDecimal.ZERO, BigDecimal::add);
        BigDecimal paid = sum(currentPayments);
        return new Statement(lines, currentPayments, closing.add(paid).subtract(purchased), purchased, paid, closing);
    }

    private static BigDecimal sum(List<SupplierSettlement> rows) {
        return rows.stream().map(SupplierSettlement::getAmount).reduce(BigDecimal.ZERO, BigDecimal::add);
    }

    private static String write(RedirectAttributes redirect, Runnable action, String notice) {
        try {
            action.run();
            redirect.addFlashAttribute("notice", notice);
        } catch (IllegalArgumentException | IllegalStateException ex) {
            redirect.addFlashAttribute("error", ex.getMessage());
        } catch (DataIntegrityViolationException ex) {
            redirect.addFlashAttribute("error", "The entry conflicts with an existing record.");
        }
        return "redirect:/supplier-payables";
    }

    private static LocalDate today() { return LocalDate.now(ZoneId.of("Asia/Manila")); }

    private static String cell(String value) {
        String safe = value.stripLeading().matches("^[=+@-].*") ? "'" + value : value;
        String quote = Character.toString(34);
        return quote + safe.replace(quote, quote.repeat(2)) + quote;
    }
}
