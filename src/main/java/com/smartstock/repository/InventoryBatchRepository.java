package com.smartstock.repository;

import com.smartstock.model.InventoryBatch;
import org.springframework.data.jpa.repository.JpaRepository;

public interface InventoryBatchRepository extends JpaRepository<InventoryBatch, Long> {
    boolean existsByRequestId(String requestId);
}
