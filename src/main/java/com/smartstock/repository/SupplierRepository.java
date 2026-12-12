
package com.smartstock.repository;

import com.smartstock.model.Supplier;
import org.springframework.data.jpa.repository.JpaRepository;

import java.util.List;
import java.util.Optional;

public interface SupplierRepository
        extends JpaRepository<Supplier, Long> {

    @org.springframework.data.jpa.repository.Lock(jakarta.persistence.LockModeType.PESSIMISTIC_WRITE)
    @org.springframework.data.jpa.repository.Query("select s from Supplier s where s.id = :id")
    Optional<Supplier> findLockedById(Long id);

    Optional<Supplier> findByCodeIgnoreCase(String code);

    boolean existsByCodeIgnoreCase(String code);

    List<Supplier> findAllByOrderByNameAscIdAsc();

    List<Supplier> findByActiveTrueOrderByNameAscIdAsc();
}
