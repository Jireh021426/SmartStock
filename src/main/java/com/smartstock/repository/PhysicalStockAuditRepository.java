
package com.smartstock.repository;

import com.smartstock.model.PhysicalStockAudit;
import jakarta.persistence.LockModeType;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Lock;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

import java.util.List;
import java.util.Optional;
import java.time.LocalDateTime;

public interface PhysicalStockAuditRepository
        extends JpaRepository<PhysicalStockAudit, Long> {

    List<PhysicalStockAudit> findAllByOrderByCountedAtDescIdDesc();

    List<PhysicalStockAudit> findAllByBatchReferenceOrderByProductIdAsc(String batchReference);

    @Query("select a.id from PhysicalStockAudit a where a.batchReference = :batch and a.status = :status order by a.product.id")
    List<Long> findBatchIds(String batch, PhysicalStockAudit.Status status);

    @Query("select a.product.id from PhysicalStockAudit a where a.id = :id")
    Optional<Long> findProductId(Long id);

    interface LastCount {
        Long getProductId();
        LocalDateTime getCountedAt();
    }

    @Query("select a.product.id as productId, max(a.countedAt) as countedAt from PhysicalStockAudit a group by a.product.id")
    List<LastCount> lastCountByProduct();

    long countByStatus(PhysicalStockAudit.Status status);



    boolean existsByLocationIdAndProductIdAndStatus(
            Long locationId,
            Long productId,
            PhysicalStockAudit.Status status);

    @Lock(LockModeType.PESSIMISTIC_WRITE)
    @Query("select a from PhysicalStockAudit a where a.id = :id")
    Optional<PhysicalStockAudit> findLockedById(@Param("id") Long id);
}
