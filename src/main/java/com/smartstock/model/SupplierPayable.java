package com.smartstock.model;

import jakarta.persistence.*;
import java.math.BigDecimal;
import java.time.LocalDate;

@Entity
@Table(uniqueConstraints = @UniqueConstraint(name = "uk_supplier_payable_delivery",
        columnNames = {"supplier_id", "delivery_key"}))
public class SupplierPayable {
    @Id @GeneratedValue(strategy = GenerationType.IDENTITY)
    private Long id;
    @ManyToOne(optional = false)
    private Supplier supplier;
    @Column(nullable = false, length = 80)
    private String deliveryKey;
    @Column(nullable = false, length = 80)
    private String invoice;
    @Column(nullable = false)
    private LocalDate invoiceDate;
    @Column(nullable = false)
    private LocalDate dueDate;
    @Column(nullable = false, precision = 19, scale = 2)
    private BigDecimal amount;
    @Column(nullable = false, precision = 19, scale = 2)
    private BigDecimal outstanding;
    @Column(nullable = false, length = 255)
    private String evidence;
    @Column(nullable = false, length = 255)
    private String recordedBy;

    protected SupplierPayable() {}

    public SupplierPayable(Supplier supplier, String deliveryKey, String invoice, LocalDate invoiceDate,
                           LocalDate dueDate, BigDecimal amount, String evidence, String recordedBy) {
        this.supplier = supplier;
        this.deliveryKey = deliveryKey;
        this.invoice = invoice;
        this.invoiceDate = invoiceDate;
        this.dueDate = dueDate;
        this.amount = amount;
        this.outstanding = amount;
        this.evidence = evidence;
        this.recordedBy = recordedBy;
    }

    public void applyPayment(BigDecimal amount) {
        if (amount.signum() <= 0 || amount.compareTo(outstanding) > 0) {
            throw new IllegalArgumentException("Payment must be positive and cannot exceed the outstanding balance.");
        }
        outstanding = outstanding.subtract(amount);
    }

    public Long getId() { return id; }
    public Supplier getSupplier() { return supplier; }
    public String getDeliveryKey() { return deliveryKey; }
    public String getInvoice() { return invoice; }
    public LocalDate getInvoiceDate() { return invoiceDate; }
    public LocalDate getDueDate() { return dueDate; }
    public BigDecimal getAmount() { return amount; }
    public BigDecimal getOutstanding() { return outstanding; }
    public String getEvidence() { return evidence; }
    public String getRecordedBy() { return recordedBy; }
}
