package com.smartstock.repository;

import com.smartstock.model.DailyStockClosing;
import org.springframework.data.jpa.repository.JpaRepository;
import java.time.LocalDate;
import java.util.List;

public interface DailyStockClosingRepository extends JpaRepository<DailyStockClosing, Long> {
    boolean existsByBusinessDateAndLocationIdAndProductIdAndStatusAndReopenedAtIsNull(
            LocalDate date, Long locationId, Long productId, DailyStockClosing.Status status);

    @org.springframework.data.jpa.repository.Query("select c.product.id from DailyStockClosing c where c.id = :id")
    java.util.Optional<Long> productId(Long id);

    List<DailyStockClosing> findByBusinessDateOrderByIdDesc(LocalDate businessDate);
    List<DailyStockClosing> findByBusinessDateAndLocationIdAndProductIdOrderByIdDesc(
            LocalDate businessDate, Long locationId, Long productId);
    List<DailyStockClosing> findByLocationIdAndBusinessDateLessThanEqualOrderByIdAsc(Long locationId, LocalDate through);
}
