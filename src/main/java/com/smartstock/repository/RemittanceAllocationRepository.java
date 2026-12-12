package com.smartstock.repository;

import com.smartstock.model.RemittanceAllocation;
import org.springframework.data.jpa.repository.JpaRepository;
import java.util.List;

public interface RemittanceAllocationRepository extends JpaRepository<RemittanceAllocation, Long> {
    List<RemittanceAllocation> findByRemittanceIdAndSourceAndReleasedAtIsNull(
            Long remittanceId, RemittanceAllocation.Source source);
    List<RemittanceAllocation> findAllByOrderByBusinessDateDescIdDesc();
    boolean existsByKindAndReference(RemittanceAllocation.Kind kind, String reference);
}
