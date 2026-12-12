package com.smartstock.model;

import jakarta.persistence.*;
import java.math.BigDecimal;
import java.time.LocalDateTime;

@Entity
public class IndependentDeliveryDispatch {
    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    private Long id;

    @Column(precision = 19, scale = 2)
    private BigDecimal allocatedCost;

    @Column(precision = 14, scale = 3)
    private BigDecimal legacyCostWeightKg;

    public void captureCost(BigDecimal cost, BigDecimal legacyKg) {
        allocatedCost = cost;
        legacyCostWeightKg = legacyKg;
    }

    public void applyCostTo(Sale sale) {
        if (allocatedCost != null) {
            sale.captureAllocatedCost(allocatedCost, legacyCostWeightKg);
        }
    }

    @ManyToOne(optional = false)
    private Product product;
    @ManyToOne(optional = false)
    private Customer customer;
    @ManyToOne(optional = false)
    private StockLocation location;
    @ManyToOne(optional = false)
    private Employee sender;
    @ManyToOne
    private Employee receiver;
    @OneToOne
    private Sale sale;

    @Column(nullable = false, precision = 14, scale = 3)
    private BigDecimal weightKg;
    @Column(nullable = false, precision = 12, scale = 2)
    private BigDecimal pricePerKg;
    @Column(nullable = false, unique = true, length = 36)
    private String requestId;
    @Column(nullable = false)
    private LocalDateTime dispatchedAt;
    private LocalDateTime receivedAt;
    private String note;

    protected IndependentDeliveryDispatch() {}

    public IndependentDeliveryDispatch(Product product, Customer customer, StockLocation location,
            Employee sender, BigDecimal weightKg, BigDecimal pricePerKg, String requestId, String note) {
        this.product = product;
        this.customer = customer;
        this.location = location;
        this.sender = sender;
        this.weightKg = weightKg;
        this.pricePerKg = pricePerKg;
        this.requestId = requestId;
        this.note = note;
        this.dispatchedAt = LocalDateTime.now();
    }

    public void confirm(Employee receiver, Sale sale) {
        this.receiver = receiver;
        this.sale = sale;
        this.receivedAt = LocalDateTime.now();
    }

    public Long getId() { return id; }
    public Product getProduct() { return product; }
    public Customer getCustomer() { return customer; }
    public StockLocation getLocation() { return location; }
    public Employee getSender() { return sender; }
    public Employee getReceiver() { return receiver; }
    public Sale getSale() { return sale; }
    public BigDecimal getWeightKg() { return weightKg; }
    public BigDecimal getPricePerKg() { return pricePerKg; }
    public String getRequestId() { return requestId; }
    public LocalDateTime getDispatchedAt() { return dispatchedAt; }
    public LocalDateTime getReceivedAt() { return receivedAt; }
    public String getNote() { return note; }
}
