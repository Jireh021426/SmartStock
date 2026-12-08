package com.smartstock.model;

import jakarta.persistence.*;

@Entity
public class InventoryBatch {
    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    private Long id;

    @Column(nullable = false, unique = true, length = 36)
    private String requestId;

    @Column(nullable = false, length = 255)
    private String recordedBy;

    protected InventoryBatch() {}

    public InventoryBatch(String requestId, String recordedBy) {
        this.requestId = requestId;
        this.recordedBy = recordedBy;
    }

    public Long getId() { return id; }
    public String getRecordedBy() { return recordedBy; }
}
