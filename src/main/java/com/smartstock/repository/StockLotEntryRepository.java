package com.smartstock.repository;

import com.smartstock.model.StockLot;
import com.smartstock.model.StockLotEntry;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Query;
import java.math.BigDecimal;
import java.util.List;

public interface StockLotEntryRepository extends JpaRepository<StockLotEntry, Long> {
    org.springframework.data.domain.Page<StockLotEntry> findByLotIdOrderByIdDesc(
            Long lotId, org.springframework.data.domain.Pageable page);

    interface Position {
        StockLot getLot();
        BigDecimal getRemaining();
    }

    interface LocatedPosition extends Position {
        com.smartstock.model.StockLocation getLocation();
    }

    @Query("""
        select e.lot as lot, e.location as location, sum(e.deltaKg) as remaining from StockLotEntry e
        where e.location is not null group by e.lot, e.location
        having sum(e.deltaKg) > 0 order by e.location.name, e.lot.receivedDate, e.lot.id
        """)
    List<LocatedPosition> available();

    @Query("""
        select e.lot as lot, sum(e.deltaKg) as remaining from StockLotEntry e
        where e.location.id = :location and e.lot.product.id = :product
        group by e.lot having sum(e.deltaKg) > 0 order by e.lot.receivedDate, e.lot.id
        """)
    List<Position> atLocation(Long location, Long product);

    @Query("""
        select e.lot as lot, sum(e.deltaKg) as remaining from StockLotEntry e
        where e.transfer.id = :transfer and e.location is null
        group by e.lot having sum(e.deltaKg) > 0 order by e.lot.receivedDate, e.lot.id
        """)
    List<Position> inTransit(Long transfer);
}
