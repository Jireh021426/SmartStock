package com.smartstock.repository;

import com.smartstock.model.StockMovement;
import com.smartstock.model.MovementType;

import org.springframework.data.domain.Page;
import org.springframework.data.domain.Pageable;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Query;

import java.util.List;
import java.time.LocalDateTime;
import java.time.LocalDate;

public interface StockMovementRepository
        extends JpaRepository<StockMovement, Long> {

    @Query("""
            select m from StockMovement m join fetch m.location join fetch m.product
            where m.businessDate = :day and m.batch is not null and m.supplier is not null
                  and m.type = com.smartstock.model.MovementType.STOCK_IN
            order by m.batch.id desc, m.id
            """)
    List<StockMovement> deliveriesForDay(LocalDate day);

    // Existing method retained for ReportService.
    List<StockMovement> findAllByOrderByRecordedAtDescIdDesc();

    // Paginated history, newest records first.
    Page<StockMovement> findAllByOrderByRecordedAtDescIdDesc(
            Pageable pageable);

    long countByType(MovementType type);

    boolean existsByProductIdAndLocationIdAndRecordedAtAfter(
            Long productId, Long locationId, LocalDateTime recordedAt);

    boolean existsByProductId(Long productId);

    @Query("""
            select m from StockMovement m
            where m.location.id = :locationId and m.product.id = :productId
              and (m.businessDate = :date or (m.businessDate is null
                   and m.recordedAt >= :start and m.recordedAt < :end))
              and m.recordedAt <= :countedAt
            """)
    List<StockMovement> forClosing(Long locationId, Long productId, LocalDate date,
                                  LocalDateTime start, LocalDateTime end, LocalDateTime countedAt);

    @Query("""
            select m from StockMovement m
            where m.location.id = :locationId and (:productId is null or m.product.id = :productId)
              and (m.businessDate <= :through or (m.businessDate is null and m.recordedAt < :endExclusive))
            """)
    List<StockMovement> locationBalanceMovements(Long locationId, Long productId, LocalDate through,
                                                 LocalDateTime endExclusive);

    @Query("""
            select m from StockMovement m left join fetch m.supplier
            where m.product.id = :productId and m.type = com.smartstock.model.MovementType.STOCK_IN
              and m.purchaseCostPerKg > 0
              and coalesce(m.businessDate, cast(m.recordedAt as LocalDate)) <= :businessDate
            order by case when m.supplier.id = :supplierId then 0 else 1 end,
                     coalesce(m.businessDate, cast(m.recordedAt as LocalDate)) desc,
                     m.recordedAt desc, m.id desc
            """)
    List<StockMovement> purchaseHistory(Long productId, Long supplierId, LocalDate businessDate, Pageable page);
}
