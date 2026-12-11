package com.smartstock.repository;

import com.smartstock.model.IndependentDeliveryDispatch;
import jakarta.persistence.LockModeType;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Lock;
import org.springframework.data.jpa.repository.Query;

import java.util.List;
import java.util.Optional;

public interface IndependentDeliveryDispatchRepository extends JpaRepository<IndependentDeliveryDispatch, Long> {
    List<IndependentDeliveryDispatch> findAllByOrderByDispatchedAtDescIdDesc();
    boolean existsByRequestId(String requestId);

    @Query("select d.product.id from IndependentDeliveryDispatch d where d.id = :id")
    Optional<Long> findProductIdByDispatchId(Long id);

    @Lock(LockModeType.PESSIMISTIC_WRITE)
    @Query("select d from IndependentDeliveryDispatch d where d.id = :id")
    Optional<IndependentDeliveryDispatch> findLockedById(Long id);

    boolean existsByCustomerId(Long id);
}
