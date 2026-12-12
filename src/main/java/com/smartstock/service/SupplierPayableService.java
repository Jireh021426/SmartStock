package com.smartstock.service;

import com.smartstock.model.*;
import com.smartstock.repository.*;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import java.math.BigDecimal;
import java.math.RoundingMode;
import java.time.LocalDate;
import java.time.ZoneId;
import java.util.Locale;

@Service
public class SupplierPayableService {
    private final SupplierRepository suppliers;
    private final SupplierPayableRepository payables;
    private final SupplierSettlementRepository settlements;
    private final TreasuryService treasury;

    public SupplierPayableService(SupplierRepository suppliers, SupplierPayableRepository payables,
                                  SupplierSettlementRepository settlements, TreasuryService treasury) {
        this.suppliers = suppliers;
        this.payables = payables;
        this.settlements = settlements;
        this.treasury = treasury;
    }

    @Transactional
    public void changeTerms(Long supplierId, int days) {
        supplier(supplierId).setPaymentTermDays(days);
    }

    @Transactional
    public void recordPurchase(BatchDeliveryForm delivery, BigDecimal total, String actor) {
        Supplier supplier = supplier(delivery.getSupplierId());
        LocalDate date = delivery.getBusinessDate();
        create(supplier, delivery.getDeliveryReceiptNumber(), delivery.getInvoiceReference(), date,
                date.plusDays(supplier.getPaymentTermDays()), total.setScale(2, RoundingMode.HALF_UP),
                "Credit delivery submission " + delivery.getRequestId(), actor);
    }

    @Transactional
    public void reconcile(Long supplierId, String receipt, String invoice, LocalDate invoiceDate,
                          LocalDate dueDate, BigDecimal outstanding, String evidence, String actor) {
        create(supplier(supplierId), receipt, invoice, invoiceDate, dueDate, outstanding,
                required(evidence, 255, "Supporting evidence"), actor);
    }

    private void create(Supplier supplier, String receipt, String invoice, LocalDate date, LocalDate due,
                        BigDecimal amount, String evidence, String actor) {
        String key = required(receipt, 80, "Delivery reference").toUpperCase(Locale.ROOT);
        String reference = required(invoice, 80, "Invoice reference");
        if (date == null || date.isAfter(today()) || due == null || due.isBefore(date)) {
            throw new IllegalArgumentException("Enter a valid invoice date and due date.");
        }
        validateAmount(amount);
        if (payables.existsBySupplierIdAndDeliveryKey(supplier.getId(), key)) {
            throw new IllegalStateException("A payable already exists for this supplier delivery.");
        }
        payables.save(new SupplierPayable(supplier, key, reference, date, due, amount, evidence, actor));
    }

    @Transactional
    public void settle(Long id, String reference, LocalDate date, BigDecimal amount, String actor) {
        settle(id, reference, date, amount, actor, null);
    }

    @Transactional
    public void settle(Long id, String reference, LocalDate date, BigDecimal amount, String actor, Long reserveId) {
        SupplierPayable payable = payables.findLockedById(id)
                .orElseThrow(() -> new IllegalArgumentException("Payable not found."));
        String key = required(reference, 80, "Payment reference").toUpperCase(Locale.ROOT);
        validateAmount(amount);
        if (date == null || date.isBefore(payable.getInvoiceDate()) || date.isAfter(today())) {
            throw new IllegalArgumentException("Payment date must be between the invoice date and today.");
        }
        if (settlements.existsByPayableIdAndPaymentReference(id, key)) {
            throw new IllegalStateException("This payment reference is already recorded for the payable.");
        }
        payable.applyPayment(amount);
        var settlement = new SupplierSettlement(payable, key, amount, date, actor);
        if (reserveId != null) {
            settlement.linkReserve(treasury.spendReserve(reserveId, amount, date));
        }
        settlements.save(settlement);
    }

    private Supplier supplier(Long id) {
        if (id == null) {
            throw new IllegalArgumentException("Select a supplier.");
        }
        return suppliers.findLockedById(id)
                .orElseThrow(() -> new IllegalArgumentException("Supplier not found."));
    }

    private static LocalDate today() {
        return LocalDate.now(ZoneId.of("Asia/Manila"));
    }

    private static void validateAmount(BigDecimal amount) {
        if (amount == null || amount.signum() <= 0 || amount.scale() > 2
                || amount.precision() - amount.scale() > 17) {
            throw new IllegalArgumentException("Enter a positive PHP amount with up to two decimal places.");
        }
    }

    private static String required(String value, int max, String label) {
        if (value == null || value.isBlank() || value.trim().length() > max) {
            throw new IllegalArgumentException(label + " is required and must fit within " + max + " characters.");
        }
        return value.trim();
    }
}
