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
    public OperationalAlertAdvice(RemittanceRepository remittances, StockTransferRepository transfers, PhysicalStockAuditRepository audits) {
        this.remittances = remittances; this.transfers = transfers; this.audits = audits;
    }
    @ModelAttribute("operationalAlerts")
    public Map<String, Long> alerts(Authentication auth) {
        if (auth == null || auth.getAuthorities().stream().noneMatch(a -> a.getAuthority().equals("ROLE_ADMIN") || a.getAuthority().equals("ROLE_MANAGER"))) return Map.of();
        return Map.of("remittances", remittances.countByStatus(Remittance.Status.SUBMITTED),
                "flagged", remittances.countByStatus(Remittance.Status.FLAGGED),
                "transfers", transfers.countByStatus(StockTransferStatus.DISPATCHED),
                "discrepancies", transfers.countByStatus(StockTransferStatus.DISCREPANCY),
                "audits", audits.countByStatus(PhysicalStockAudit.Status.PENDING));
    }
}
