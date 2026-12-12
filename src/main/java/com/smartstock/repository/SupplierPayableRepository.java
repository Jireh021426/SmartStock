package com.smartstock.repository;

import com.smartstock.model.SupplierPayable;
import jakarta.persistence.LockModeType;
import org.springframework.data.jpa.repository.*;
import java.util.List;
import java.util.Optional;

public interface SupplierPayableRepository extends JpaRepository<SupplierPayable, Long> {
    boolean existsBySupplierIdAndDeliveryKey(Long supplierId, String deliveryKey);
    List<SupplierPayable> findAllByOrderByDueDateAscIdAsc();

    @Lock(LockModeType.PESSIMISTIC_WRITE)
    @Query("select p from SupplierPayable p where p.id = :id")
    Optional<SupplierPayable> findLockedById(Long id);
}
