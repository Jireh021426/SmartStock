package com.smartstock.repository;

import com.smartstock.model.InventoryLossRequest;
import jakarta.persistence.LockModeType;
import org.springframework.data.jpa.repository.*;
import java.util.List;
import java.util.Optional;

public interface InventoryLossRequestRepository extends JpaRepository<InventoryLossRequest, Long> {
    List<InventoryLossRequest> findAllByOrderByIdDesc();
    boolean existsByRequestKey(String requestKey);

    @Query("select r.product.id from InventoryLossRequest r where r.id = :id")
    Optional<Long> productId(Long id);

    @Lock(LockModeType.PESSIMISTIC_WRITE)
    @Query("select r from InventoryLossRequest r where r.id = :id")
    Optional<InventoryLossRequest> findLockedById(Long id);
}
