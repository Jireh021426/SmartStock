package com.smartstock.model;

import jakarta.persistence.*;
import java.math.BigDecimal;
import java.time.LocalDate;

@Entity
public class StockLot {
    @Id @GeneratedValue(strategy = GenerationType.IDENTITY)
    private Long id;
    @ManyToOne(optional = false)
    private Product product;
    @OneToOne
    private StockMovement deliveryMovement;
    @Column(nullable = false)
    private LocalDate receivedDate;
    private LocalDate expirationDate;
    @Column(nullable = false, precision = 12, scale = 2)
    private BigDecimal unitCost;
    @Column(length = 255)
    private String openingEvidence;

    protected StockLot() {}

    public StockLot(Product product, StockMovement deliveryMovement, LocalDate receivedDate,
                    LocalDate expirationDate, BigDecimal unitCost, String openingEvidence) {
        this.product = product;
        this.deliveryMovement = deliveryMovement;
        this.receivedDate = receivedDate;
        this.expirationDate = expirationDate;
        this.unitCost = unitCost;
        this.openingEvidence = openingEvidence;
    }

    public Long getId() { return id; }
    public Product getProduct() { return product; }
    public StockMovement getDeliveryMovement() { return deliveryMovement; }
    public LocalDate getReceivedDate() { return receivedDate; }
    public LocalDate getExpirationDate() { return expirationDate; }
    public BigDecimal getUnitCost() { return unitCost; }
    public String getOpeningEvidence() { return openingEvidence; }
}
