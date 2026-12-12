package com.smartstock.model;

import jakarta.persistence.*;
import java.math.BigDecimal;
import java.time.LocalDate;
import java.time.LocalDateTime;

@Entity
@Table(uniqueConstraints = @UniqueConstraint(name = "uk_remittance_allocation_reference",
       columnNames = {"kind", "reference"}))
public class RemittanceAllocation {
    public enum Kind { BANK_DEPOSIT, SUPPLIER_RESERVE }
    public enum Source { CASH, GCASH }

    @Id @GeneratedValue(strategy = GenerationType.IDENTITY)
    private Long id;
    @Version @Column(nullable = false)
    private long version;
    @ManyToOne(optional = false)
    private Remittance remittance;
    @Enumerated(EnumType.STRING) @Column(nullable = false, length = 25)
    private Kind kind;
    @Enumerated(EnumType.STRING) @Column(nullable = false, length = 10)
    private Source source;
    @Column(nullable = false, precision = 19, scale = 2)
    private BigDecimal amount;
    @Column(nullable = false, precision = 19, scale = 2)
    private BigDecimal spentAmount = BigDecimal.ZERO.setScale(2);

    public BigDecimal getSpentAmount() { return spentAmount; }

    public BigDecimal getRemainingReserve() {
        return kind == Kind.SUPPLIER_RESERVE && releasedAt == null
                ? amount.subtract(spentAmount) : BigDecimal.ZERO.setScale(2);
    }

    public BigDecimal getCommittedAmount() {
        return releasedAt == null ? amount : spentAmount;
    }

    public void spend(BigDecimal payment, LocalDate date) {
        if (date.isBefore(businessDate) || payment.signum() <= 0
                || payment.compareTo(getRemainingReserve()) > 0) {
            throw new IllegalArgumentException("Payment exceeds the active reserve or predates it.");
        }
        spentAmount = spentAmount.add(payment);
    }
    @Column(nullable = false)
    private LocalDate businessDate;
    @Column(nullable = false, length = 80)
    private String reference;
    @Column(nullable = false, length = 255)
    private String note;
    @Column(nullable = false, length = 255)
    private String actor;
    @Column(nullable = false)
    private LocalDateTime recordedAt;
    private LocalDateTime releasedAt;
    @Column(length = 255)
    private String releasedBy;
    @Column(length = 255)
    private String releaseNote;

    protected RemittanceAllocation() {}

    public RemittanceAllocation(Remittance remittance, Kind kind, Source source, BigDecimal amount,
                                LocalDate date, String reference, String note, String actor) {
        this.remittance = remittance;
        this.kind = kind;
        this.source = source;
        this.amount = amount;
        this.businessDate = date;
        this.reference = reference;
        this.note = note;
        this.actor = actor;
        this.recordedAt = LocalDateTime.now(java.time.ZoneId.of("Asia/Manila"));
    }

    public void release(String actor, String reason) {
        if (kind != Kind.SUPPLIER_RESERVE || releasedAt != null) {
            throw new IllegalStateException("Only an active reserve can be released.");
        }
        releasedAt = LocalDateTime.now(java.time.ZoneId.of("Asia/Manila"));
        releasedBy = actor;
        releaseNote = reason;
    }

    public Long getId() { return id; }
    public Remittance getRemittance() { return remittance; }
    public Kind getKind() { return kind; }
    public Source getSource() { return source; }
    public BigDecimal getAmount() { return amount; }
    public LocalDate getBusinessDate() { return businessDate; }
    public String getReference() { return reference; }
    public String getNote() { return note; }
    public String getActor() { return actor; }
    public LocalDateTime getReleasedAt() { return releasedAt; }
    public String getReleasedBy() { return releasedBy; }
    public String getReleaseNote() { return releaseNote; }
}
