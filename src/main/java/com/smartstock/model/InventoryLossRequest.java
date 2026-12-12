package com.smartstock.model;

import jakarta.persistence.*;
import java.math.BigDecimal;
import java.time.LocalDate;
import java.time.LocalDateTime;

@Entity
public class InventoryLossRequest {
    public enum Cause { SPOILAGE, DAMAGE, MOISTURE, HANDLING, UNEXPLAINED, EXCESS, OTHER }
    public enum Status { PENDING, APPROVED, REJECTED }

    @Id @GeneratedValue(strategy = GenerationType.IDENTITY)
    private Long id;
    @ManyToOne(optional = false) private Product product;
    @ManyToOne(optional = false) private StockLocation location;
    @ManyToOne private StockLot lot;
    @ManyToOne private PhysicalStockAudit reconciledAudit;
    @Column(nullable = false, unique = true, length = 36) private String requestKey;
    @Enumerated(EnumType.STRING) @Column(nullable = false, length = 20) private Cause cause;
    @Enumerated(EnumType.STRING) @Column(nullable = false, length = 20) private Status status = Status.PENDING;
    @Column(nullable = false, precision = 14, scale = 3) private BigDecimal kg;
    @Column(nullable = false) private LocalDate businessDate;
    @Column(nullable = false, length = 255) private String reason;
    @Column(nullable = false, length = 255) private String actor;
    @Column(nullable = false) private LocalDateTime submittedAt;
    private Long balanceId;
    @Column(nullable = false) private long balanceVersion;
    @Column(nullable = false, precision = 19, scale = 2) private BigDecimal estimatedImpact;
    @Column(precision = 19, scale = 2) private BigDecimal postedImpact;
    @Column(length = 255) private String reviewer;
    @Column(length = 255) private String reviewNote;
    private LocalDateTime reviewedAt;
    @OneToOne private StockMovement movement;

    protected InventoryLossRequest() {}

    public InventoryLossRequest(Product product, StockLocation location, StockLot lot, PhysicalStockAudit audit,
                                String requestKey, Cause cause, BigDecimal kg, LocalDate businessDate,
                                String reason, String actor, LocationInventory balance, BigDecimal estimatedImpact) {
        this.product = product;
        this.location = location;
        this.lot = lot;
        this.reconciledAudit = audit;
        this.requestKey = requestKey;
        this.cause = cause;
        this.kg = kg;
        this.businessDate = businessDate;
        this.reason = reason;
        this.actor = actor;
        this.estimatedImpact = estimatedImpact;
        this.balanceId = balance == null ? null : balance.getId();
        this.balanceVersion = balance == null ? -1L : balance.getStockVersion();
        this.submittedAt = LocalDateTime.now(java.time.ZoneId.of("Asia/Manila"));
    }

    public boolean matches(LocationInventory current) {
        return current == null ? balanceId == null
                : java.util.Objects.equals(balanceId, current.getId()) && balanceVersion == current.getStockVersion();
    }

    public void review(boolean approve, String reviewer, String note, StockMovement movement, BigDecimal impact) {
        this.status = approve ? Status.APPROVED : Status.REJECTED;
        this.reviewer = reviewer;
        this.reviewNote = note;
        this.movement = movement;
        this.postedImpact = impact;
        this.reviewedAt = LocalDateTime.now(java.time.ZoneId.of("Asia/Manila"));
    }

    public Long getId() { return id; }
    public Product getProduct() { return product; }
    public StockLocation getLocation() { return location; }
    public StockLot getLot() { return lot; }
    public PhysicalStockAudit getReconciledAudit() { return reconciledAudit; }
    public Cause getCause() { return cause; }
    public Status getStatus() { return status; }
    public BigDecimal getKg() { return kg; }
    public LocalDate getBusinessDate() { return businessDate; }
    public String getReason() { return reason; }
    public String getActor() { return actor; }
    public BigDecimal getEstimatedImpact() { return estimatedImpact; }
    public BigDecimal getPostedImpact() { return postedImpact; }
    public String getReviewer() { return reviewer; }
    public String getReviewNote() { return reviewNote; }
}
