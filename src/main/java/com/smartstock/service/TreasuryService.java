package com.smartstock.service;

import com.smartstock.model.Remittance;
import com.smartstock.model.RemittanceAllocation;
import com.smartstock.model.RemittanceAllocation.Kind;
import com.smartstock.model.RemittanceAllocation.Source;
import com.smartstock.repository.RemittanceAllocationRepository;
import com.smartstock.repository.RemittanceRepository;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import java.math.BigDecimal;
import java.time.LocalDate;
import java.time.ZoneId;
import java.util.Locale;

@Service
public class TreasuryService {
    private final RemittanceRepository remittances;
    private final RemittanceAllocationRepository allocations;
    private final LocalDate fundingStart;

    public TreasuryService(RemittanceRepository remittances, RemittanceAllocationRepository allocations,
                           @org.springframework.beans.factory.annotation.Value("${smartstock.treasury-start-date:}") String fundingStart) {
        this.remittances = remittances;
        this.allocations = allocations;
        this.fundingStart = fundingStart.isBlank() ? null : LocalDate.parse(fundingStart.trim());
    }

    public LocalDate fundingStart() { return fundingStart; }

    public boolean eligible(Remittance receipt) {
        return receipt.getStatus() == Remittance.Status.VERIFIED && receipt.getVerifiedAt() != null
                && (fundingStart == null || !receipt.getBusinessDate().isBefore(fundingStart));
    }

    @Transactional
    public void allocate(Long remittanceId, Kind kind, Source source, BigDecimal amount, LocalDate date,
                         String reference, String note, String actor) {
        Remittance receipt = lock(remittanceId);
        if (!eligible(receipt)) {
            throw new IllegalStateException("Only verified remittances within the configured funding period can fund an allocation.");
        }
        if (date == null || date.isBefore(receipt.getBusinessDate())
                || date.isAfter(LocalDate.now(ZoneId.of("Asia/Manila")))) {
            throw new IllegalArgumentException("Enter an allocation date between remittance and today.");
        }
        if (amount == null || amount.signum() <= 0 || amount.scale() > 2 || kind == null || source == null) {
            throw new IllegalArgumentException("Enter a positive allocation amount and select a funding source.");
        }
        String key = text(reference, 80).toUpperCase(Locale.ROOT);
        if (allocations.existsByKindAndReference(kind, key)) {
            throw new IllegalStateException("This reference has already been recorded.");
        }
        BigDecimal confirmed = source == Source.CASH ? receipt.getConfirmedCash() : receipt.getConfirmedGcash();
        BigDecimal used = allocations.findByRemittanceIdAndSource(remittanceId, source)
                .stream().map(RemittanceAllocation::getCommittedAmount).reduce(BigDecimal.ZERO, BigDecimal::add);
        if (confirmed == null || confirmed.subtract(used).compareTo(amount) < 0) {
            throw new IllegalStateException("Allocation exceeds the unallocated verified funds for this source.");
        }
        allocations.save(new RemittanceAllocation(receipt, kind, source, amount, date, key, text(note, 255), actor));
    }

    @Transactional
    public void release(Long allocationId, String note, String actor) {
        var reserve = lockReserve(allocationId);
        if (reserve.getReleasedAt() != null) {
            throw new IllegalStateException("Reserve was already released.");
        }
        reserve.release(actor, text(note, 255));
    }

    @Transactional(propagation = org.springframework.transaction.annotation.Propagation.MANDATORY)
    public RemittanceAllocation spendReserve(Long id, BigDecimal amount, LocalDate date) {
        var reserve = lockReserve(id);
        reserve.spend(amount, date);
        return reserve;
    }

    private RemittanceAllocation lockReserve(Long id) {
        Long remittanceId = allocations.remittanceId(id)
                .orElseThrow(() -> new IllegalArgumentException("Reserve not found."));
        lock(remittanceId);
        return allocations.findById(id).orElseThrow();
    }

    private Remittance lock(Long id) {
        return remittances.findByIdForUpdate(id).orElseThrow(() -> new IllegalArgumentException("Remittance not found."));
    }

    private static String text(String value, int max) {
        if (value == null || value.isBlank() || value.trim().length() > max) {
            throw new IllegalArgumentException("Reference and notes are required within their field limits.");
        }
        return value.trim();
    }
}
