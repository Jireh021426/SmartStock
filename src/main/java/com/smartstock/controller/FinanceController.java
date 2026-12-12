package com.smartstock.controller;

import com.smartstock.model.*;
import com.smartstock.repository.*;
import com.smartstock.service.ReportService;
import com.smartstock.service.TreasuryService;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.dao.OptimisticLockingFailureException;
import org.springframework.format.annotation.DateTimeFormat;
import org.springframework.security.core.Authentication;
import org.springframework.stereotype.Controller;
import org.springframework.ui.Model;
import org.springframework.web.bind.annotation.*;
import org.springframework.web.servlet.mvc.support.RedirectAttributes;
import java.math.BigDecimal;
import java.time.LocalDate;
import java.time.ZoneId;
import java.util.Objects;
import java.util.stream.Stream;

@Controller
@RequestMapping("/finance")
public class FinanceController {
    private final ReportService reports;
    private final TreasuryService treasury;
    private final RemittanceRepository remittances;
    private final RemittanceAllocationRepository allocations;
    private final SupplierPayableRepository payables;
    private final CustomerRepository customers;

    public FinanceController(ReportService reports, TreasuryService treasury, RemittanceRepository remittances,
                             RemittanceAllocationRepository allocations, SupplierPayableRepository payables,
                             CustomerRepository customers) {
        this.reports = reports;
        this.treasury = treasury;
        this.remittances = remittances;
        this.allocations = allocations;
        this.payables = payables;
        this.customers = customers;
    }

    @GetMapping
    public String index(@RequestParam(required = false) @DateTimeFormat(iso = DateTimeFormat.ISO.DATE) LocalDate from,
                        @RequestParam(required = false) @DateTimeFormat(iso = DateTimeFormat.ISO.DATE) LocalDate through,
                        Model model) {
        LocalDate today = LocalDate.now(ZoneId.of("Asia/Manila"));
        LocalDate start = from == null ? today.withDayOfMonth(1) : from;
        LocalDate end = through == null ? today : through;
        if (start.isAfter(end) || end.isAfter(today) || start.plusYears(1).isBefore(end)) {
            throw new org.springframework.web.server.ResponseStatusException(
                    org.springframework.http.HttpStatus.BAD_REQUEST, "Select a date range of up to one year.");
        }
        var all = remittances.findAllByOrderBySubmittedAtDesc();
        var verified = all.stream().filter(r -> r.getStatus() == Remittance.Status.VERIFIED).toList();
        var eligible = verified.stream().filter(treasury::eligible).toList();
        var history = allocations.findAllByOrderByBusinessDateDescIdDesc();
        var committed = history.stream().filter(a -> treasury.eligible(a.getRemittance())).toList();
        BigDecimal cash = sum(eligible.stream().map(Remittance::getConfirmedCash));
        BigDecimal gcash = sum(eligible.stream().map(Remittance::getConfirmedGcash));
        var active = history.stream().filter(a -> a.getReleasedAt() == null).toList();
        BigDecimal deposits = sum(active.stream().filter(a -> a.getKind() == RemittanceAllocation.Kind.BANK_DEPOSIT)
                .map(RemittanceAllocation::getAmount));
        BigDecimal reserved = sum(active.stream().filter(a -> a.getKind() == RemittanceAllocation.Kind.SUPPLIER_RESERVE)
                .map(RemittanceAllocation::getRemainingReserve));
        model.addAttribute("report", reports.dashboard(start, end.plusDays(1)));
        model.addAttribute("from", start);
        model.addAttribute("through", end);
        model.addAttribute("today", today);
        model.addAttribute("verified", verified);
        model.addAttribute("eligible", eligible);
        model.addAttribute("fundingStart", treasury.fundingStart());
        model.addAttribute("unverified", all.size() - verified.size());
        model.addAttribute("flagged", all.stream().filter(r -> r.getStatus() == Remittance.Status.FLAGGED).toList());
        model.addAttribute("history", history);
        model.addAttribute("deposits", deposits);
        model.addAttribute("reserved", reserved);
        model.addAttribute("cashAvailable", cash.subtract(sum(committed.stream()
                .filter(a -> a.getSource() == RemittanceAllocation.Source.CASH).map(RemittanceAllocation::getCommittedAmount))));
        model.addAttribute("gcashAvailable", gcash.subtract(sum(committed.stream()
                .filter(a -> a.getSource() == RemittanceAllocation.Source.GCASH).map(RemittanceAllocation::getCommittedAmount))));
        model.addAttribute("receivables", sum(customers.findAll().stream().map(Customer::getBalance)));
        model.addAttribute("payables", sum(payables.findAll().stream().map(SupplierPayable::getOutstanding)));
        return "finance";
    }

    @PostMapping("/allocate")
    public String allocate(@RequestParam Long remittanceId, @RequestParam RemittanceAllocation.Kind kind,
                           @RequestParam RemittanceAllocation.Source source, @RequestParam BigDecimal amount,
                           @RequestParam @DateTimeFormat(iso = DateTimeFormat.ISO.DATE) LocalDate date,
                           @RequestParam String reference, @RequestParam String note, Authentication auth,
                           RedirectAttributes redirect) {
        return post(redirect, () -> treasury.allocate(remittanceId, kind, source, amount, date,
                reference, note, auth.getName()), "Allocation recorded.");
    }

    @PostMapping("/release")
    public String release(@RequestParam Long allocationId, @RequestParam String note, Authentication auth,
                          RedirectAttributes redirect) {
        return post(redirect, () -> treasury.release(allocationId, note, auth.getName()), "Reserve released.");
    }

    private static String post(RedirectAttributes redirect, Runnable write, String notice) {
        try {
            write.run();
            redirect.addFlashAttribute("notice", notice);
        } catch (IllegalArgumentException | IllegalStateException ex) {
            redirect.addFlashAttribute("error", ex.getMessage());
        } catch (DataIntegrityViolationException | OptimisticLockingFailureException ex) {
            redirect.addFlashAttribute("error", "The allocation conflicts with an existing record.");
        }
        return "redirect:/finance";
    }

    private static BigDecimal sum(Stream<BigDecimal> amounts) {
        return amounts.filter(Objects::nonNull).reduce(BigDecimal.ZERO.setScale(2), BigDecimal::add);
    }
}
