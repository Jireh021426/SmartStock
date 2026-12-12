package com.smartstock.controller;

import com.smartstock.repository.*;
import com.smartstock.model.*;
import org.springframework.web.bind.annotation.ControllerAdvice;
import org.springframework.web.bind.annotation.ModelAttribute;
import org.springframework.security.core.Authentication;
import java.util.Map;

@ControllerAdvice(assignableTypes = ReportController.class)
public class OperationalAlertAdvice {
    private final RemittanceRepository remittances;
    private final StockTransferRepository transfers;
    private final PhysicalStockAuditRepository audits;
    private final SupplierPayableRepository payables;
    private final RemittanceAllocationRepository allocations;
    public OperationalAlertAdvice(RemittanceRepository remittances, StockTransferRepository transfers, PhysicalStockAuditRepository audits,
                                  SupplierPayableRepository payables, RemittanceAllocationRepository allocations) {
        this.remittances = remittances; this.transfers = transfers; this.audits = audits;
        this.payables = payables;
        this.allocations = allocations;
    }
    @ModelAttribute("financialControls")
    public Map<String, java.math.BigDecimal> finances(Authentication auth) {
        if (!canSeeFinance(auth)) return Map.of();
        return Map.of("payables", payables.outstandingTotal(),
                "deposits", allocations.totalByKind(RemittanceAllocation.Kind.BANK_DEPOSIT));
    }

    private boolean canSeeFinance(Authentication auth) {
        return auth != null && auth.getAuthorities().stream()
                .anyMatch(a -> a.getAuthority().equals("ROLE_ADMIN") || a.getAuthority().equals("ROLE_MANAGER"));
    }

    @ModelAttribute("operationalAlerts")
    public Map<String, Long> alerts(Authentication auth) {
        if (!canSeeFinance(auth)) return Map.of();
        return Map.of("remittances", remittances.countByStatus(Remittance.Status.SUBMITTED),
                "flagged", remittances.countByStatus(Remittance.Status.FLAGGED),
                "transfers", transfers.countByStatus(StockTransferStatus.DISPATCHED),
                "discrepancies", transfers.countByStatus(StockTransferStatus.DISCREPANCY),
                "audits", audits.countByStatus(PhysicalStockAudit.Status.PENDING),
                "suppliers", payables.countByOutstandingGreaterThanAndDueDateBefore(java.math.BigDecimal.ZERO,
                        com.smartstock.service.BusinessDayGuard.today()));
    }
}
