package com.smartstock.repository;

import com.smartstock.model.SupplierSettlement;
import org.springframework.data.jpa.repository.JpaRepository;
import java.util.List;

public interface SupplierSettlementRepository extends JpaRepository<SupplierSettlement, Long> {
    boolean existsByPayableIdAndPaymentReference(Long payableId, String paymentReference);
    List<SupplierSettlement> findAllByOrderByPaymentDateDesc();
}
