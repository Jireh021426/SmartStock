package com.smartstock.service;

import com.smartstock.model.RemittanceAllocation;
import com.smartstock.repository.*;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.time.temporal.ChronoUnit;
import java.util.*;
import java.util.stream.Collectors;

@Service
public class DashboardInsights {
    public record Lot(long id, String product, String location, BigDecimal kg, long age, String expiry) {}
    public record Invoice(String supplier, String number, BigDecimal amount, String due) {}
    public record Snapshot(List<Lot> lots, Map<String, BigDecimal> stock, Invoice nextInvoice, BigDecimal cash) {}

    private final StockLotEntryRepository entries;
    private final LocationInventoryRepository balances;
    private final SupplierPayableRepository payables;
    private final DashboardStock stock;
    private final TreasuryService treasury;
    private final RemittanceRepository receipts;
    private final RemittanceAllocationRepository allocations;
    private final int warningAge;

    public DashboardInsights(StockLotEntryRepository entries, LocationInventoryRepository balances,
            SupplierPayableRepository payables, DashboardStock stock, TreasuryService treasury,
            RemittanceRepository receipts, RemittanceAllocationRepository allocations,
            @Value("${smartstock.stock-lot-warning-days:3}") int warningAge) {
        this.entries = entries;
        this.balances = balances;
        this.payables = payables;
        this.stock = stock;
        this.treasury = treasury;
        this.receipts = receipts;
        this.allocations = allocations;
        this.warningAge = warningAge;
    }

    @Transactional(readOnly = true)
    public Snapshot snapshot(LocalDate today) {
        var lots = entries.available().stream()
                .filter(p -> stock.includeLegacy() || !"LEGACY".equalsIgnoreCase(p.getLocation().getCode()))
                .map(p -> new Lot(p.getLot().getId(), p.getLot().getProduct().getName(), p.getLocation().getName(),
                        p.getRemaining(), ChronoUnit.DAYS.between(p.getLot().getReceivedDate(), today),
                        Objects.toString(p.getLot().getExpirationDate(), null)))
                .filter(l -> l.age() >= warningAge || l.expiry() != null && !LocalDate.parse(l.expiry()).isAfter(today.plusDays(1)))
                .sorted(Comparator.comparingLong(Lot::age).reversed().thenComparingLong(Lot::id)).toList();
        var locations = balances.findAll().stream()
                .filter(b -> stock.includeLegacy() || !"LEGACY".equalsIgnoreCase(b.getLocation().getCode()))
                .collect(Collectors.toMap(b -> b.getLocation().getName(), b -> b.getStockKg(), BigDecimal::add));
        var invoice = payables.findAllByOrderByDueDateAscIdAsc().stream()
                .filter(p -> p.getOutstanding().signum() > 0)
                .map(p -> new Invoice(p.getSupplier().getName(), p.getInvoice(), p.getOutstanding(), p.getDueDate().toString()))
                .findFirst().orElse(null);
        var committed = allocations.findAll().stream()
                .filter(a -> a.getSource() == RemittanceAllocation.Source.CASH)
                .collect(Collectors.toMap(a -> a.getRemittance().getId(), RemittanceAllocation::getCommittedAmount, BigDecimal::add));
        var cash = receipts.findAll().stream().filter(treasury::eligible).filter(r -> r.getConfirmedCash() != null)
                .map(r -> r.getConfirmedCash().subtract(committed.getOrDefault(r.getId(), BigDecimal.ZERO)))
                .reduce(BigDecimal.ZERO, BigDecimal::add);
        return new Snapshot(lots, locations, invoice, cash);
    }
}
