package com.smartstock.repository;

import com.smartstock.model.RemittanceAllocation;
import org.springframework.data.jpa.repository.JpaRepository;
import java.util.List;

public interface RemittanceAllocationRepository extends JpaRepository<RemittanceAllocation, Long> {
    List<RemittanceAllocation> findByRemittanceIdAndSourceAndReleasedAtIsNull(
            Long remittanceId, RemittanceAllocation.Source source);
    List<RemittanceAllocation> findByRemittanceIdAndSource(Long remittanceId, RemittanceAllocation.Source source);
    List<RemittanceAllocation> findAllByOrderByBusinessDateDescIdDesc();

    @org.springframework.data.jpa.repository.Query("select a.remittance.id from RemittanceAllocation a where a.id = :id")
    java.util.Optional<Long> remittanceId(Long id);
    @org.springframework.data.jpa.repository.Query("select coalesce(sum(a.amount), 0) from RemittanceAllocation a where a.kind = :kind")
    java.math.BigDecimal totalByKind(RemittanceAllocation.Kind kind);

    boolean existsByKindAndReference(RemittanceAllocation.Kind kind, String reference);
}
