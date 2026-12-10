package com.smartstock.repository;
import com.smartstock.model.Sale;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;
import java.math.BigDecimal;
import java.time.LocalDateTime;
import java.time.LocalDate;
import java.util.List;
public interface SaleRepository extends JpaRepository<Sale,Long>{
   boolean existsByProductId(Long productId);
  java.util.List<Sale> findByBusinessDate(LocalDate businessDate);
  java.util.List<Sale> findByBusinessDateGreaterThanEqualAndBusinessDateLessThan(LocalDate start, LocalDate end);
  java.util.List<Sale> findByBusinessDateIsNullAndSoldAtGreaterThanEqualAndSoldAtLessThan(LocalDateTime start, LocalDateTime end);
  boolean existsByDeliveryReference(String deliveryReference);
  boolean existsByDeliveryRequestId(String deliveryRequestId);
  java.util.List<Sale> findByDeliveryReferenceIsNotNullOrderBySoldAtDescIdDesc();
 List<Sale> findAllByOrderBySoldAtDescIdDesc();
 List<Sale> findBySoldAtGreaterThanEqualAndSoldAtLessThan(LocalDateTime start,LocalDateTime end);

 @Query("""
         select coalesce(s.businessDate, cast(s.soldAt as LocalDate)) as effectiveDate,
                sum(s.total) as revenue
         from Sale s
         where (s.businessDate >= :startDate and s.businessDate < :endDate)
            or (s.businessDate is null and s.soldAt >= :startTime and s.soldAt < :endTime)
         group by coalesce(s.businessDate, cast(s.soldAt as LocalDate))
         """)
 List<DailyRevenue> sumRecordedRevenueByDate(
         @Param("startDate") LocalDate startDate, @Param("endDate") LocalDate endDate,
         @Param("startTime") LocalDateTime startTime, @Param("endTime") LocalDateTime endTime);

 interface DailyRevenue {
     LocalDate getEffectiveDate();
     BigDecimal getRevenue();
 }

 @Query("""
         select p.name as productName, p.sku as sku, p.stockKg as stockKg,
                sum(s.weightKg) as soldKg, sum(s.total) as salesTotal
         from Sale s join s.product p
         where (s.businessDate >= :startDate and s.businessDate < :endDate)
            or (s.businessDate is null and s.soldAt >= :startTime and s.soldAt < :endTime)
         group by p.id, p.name, p.sku, p.stockKg
         """)
 List<ProductSalesTotal> forecastSales(
         @Param("startDate") LocalDate startDate, @Param("endDate") LocalDate endDate,
         @Param("startTime") LocalDateTime startTime, @Param("endTime") LocalDateTime endTime);

 interface ProductSalesTotal {
     String getProductName();
     String getSku();
     BigDecimal getStockKg();
     BigDecimal getSoldKg();
     BigDecimal getSalesTotal();
 }
}
