package com.smartstock.model;

import jakarta.persistence.*;
import java.math.BigDecimal;
import java.time.LocalDateTime;

@Entity
@Table(indexes = {
    @Index(name = "idx_lot_entry_location", columnList = "location_id, lot_id"),
    @Index(name = "idx_lot_entry_transfer", columnList = "transfer_id, lot_id")
})
public class StockLotEntry {
    @Id @GeneratedValue(strategy = GenerationType.IDENTITY)
    private Long id;
    @ManyToOne(optional = false)
    private StockLot lot;
    @ManyToOne
    private StockLocation location;
    @ManyToOne
    private StockTransfer transfer;
    @ManyToOne
    private StockMovement movement;
    @ManyToOne
    private Sale sale;
    @Column(nullable = false, precision = 14, scale = 3)
    private BigDecimal deltaKg;
    @Column(nullable = false)
    private LocalDateTime recordedAt;

    public Long getId() { return id; }
    public StockLot getLot() { return lot; }
    public StockLocation getLocation() { return location; }
    public StockTransfer getTransfer() { return transfer; }
    public StockMovement getMovement() { return movement; }
    public Sale getSale() { return sale; }
    public BigDecimal getDeltaKg() { return deltaKg; }
    public LocalDateTime getRecordedAt() { return recordedAt; }

    protected StockLotEntry() {}

    public StockLotEntry(StockLot lot, StockLocation location, StockTransfer transfer,
                         StockMovement movement, Sale sale, BigDecimal deltaKg) {
        this.lot = lot;
        this.location = location;
        this.transfer = transfer;
        this.movement = movement;
        this.sale = sale;
        this.deltaKg = deltaKg;
        this.recordedAt = LocalDateTime.now();
    }
}
