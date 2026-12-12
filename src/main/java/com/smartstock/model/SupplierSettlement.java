package com.smartstock.model;

import jakarta.persistence.*;
import java.math.BigDecimal;
import java.time.LocalDate;

@Entity
@Table(uniqueConstraints = @UniqueConstraint(name = "uk_supplier_settlement_reference",
        columnNames = {"payable_id", "payment_reference"}))
public class SupplierSettlement {
    @Id @GeneratedValue(strategy = GenerationType.IDENTITY)
    private Long id;
    @ManyToOne(optional = false)
    private SupplierPayable payable;
    @ManyToOne
    private RemittanceAllocation reserve;

    public RemittanceAllocation getReserve() { return reserve; }

    public void linkReserve(RemittanceAllocation reserve) {
        this.reserve = reserve;
    }
    @Column(nullable = false, length = 80)
    private String paymentReference;
    @Column(nullable = false, precision = 19, scale = 2)
    private BigDecimal amount;
    @Column(nullable = false)
    private LocalDate paymentDate;
    @Column(nullable = false, length = 255)
    private String recordedBy;

    protected SupplierSettlement() {}

    public SupplierSettlement(SupplierPayable payable, String reference, BigDecimal amount,
                              LocalDate paymentDate, String recordedBy) {
        this.payable = payable;
        this.paymentReference = reference;
        this.amount = amount;
        this.paymentDate = paymentDate;
        this.recordedBy = recordedBy;
    }

    public SupplierPayable getPayable() { return payable; }
    public String getPaymentReference() { return paymentReference; }
    public BigDecimal getAmount() { return amount; }
    public LocalDate getPaymentDate() { return paymentDate; }
    public String getRecordedBy() { return recordedBy; }
}
