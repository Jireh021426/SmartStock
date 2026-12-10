package com.smartstock.service;

import com.smartstock.model.DailyStockClosing;
import com.smartstock.model.MovementCategory;
import com.smartstock.model.MovementType;
import com.smartstock.model.StockMovement;
import com.smartstock.repository.DailyStockClosingRepository;
import com.smartstock.repository.StockMovementRepository;
import com.smartstock.repository.LocationInventoryRepository;
import com.smartstock.repository.StockLocationRepository;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.time.ZoneId;
import java.util.*;

@Service
public class LocationBalanceHistory {
    public static final ZoneId MANILA = ZoneId.of("Asia/Manila");
    private static final BigDecimal ZERO = BigDecimal.ZERO.setScale(3);
    private final StockMovementRepository movements;
    private final DailyStockClosingRepository closings;
    private final LocationInventoryRepository inventories;
    private final StockLocationRepository locations;

    public LocationBalanceHistory(StockMovementRepository movements, DailyStockClosingRepository closings,
                                  LocationInventoryRepository inventories, StockLocationRepository locations) {
        this.movements = movements;
        this.closings = closings;
        this.inventories = inventories;
        this.locations = locations;
    }

    public record Day(LocalDate date, BigDecimal opening, BigDecimal stockIn, BigDecimal sold,
                      BigDecimal otherOut, BigDecimal closing, boolean snapshotMismatch) {}

    private static class Activity {
        BigDecimal stockIn = ZERO;
        BigDecimal sold = ZERO;
        BigDecimal otherOut = ZERO;
        BigDecimal snapshot;

        void add(StockMovement move) {
            if (move.getType() == MovementType.STOCK_IN) {
                stockIn = stockIn.add(move.getWeightKg());
            } else if (move.getCategory() == MovementCategory.SALE
                    || (move.getCategory() == null && move.getReason().startsWith("SALE #"))) {
                sold = sold.add(move.getWeightKg());
            } else {
                otherOut = otherOut.add(move.getWeightKg());
            }
        }
    }

    @Transactional(readOnly = true)
    public List<Day> read(Long locationId, Long productId, LocalDate from, LocalDate to) {
        var activity = new TreeMap<LocalDate, Map<Long, Activity>>();
        boolean legacy = locations.findByCode("LEGACY").filter(location -> locationId.equals(location.getId())).isPresent();
        // LEGACY was seeded directly into LocationInventory. Recover its unlogged
        // opening balance by removing the net effect of every subsequent movement.
        var through = legacy ? LocalDate.now(MANILA) : to;
        var balances = new HashMap<Long, BigDecimal>();
        if (legacy) {
            for (var balance : inventories.findByLocationId(locationId)) {
                var id = balance.getProduct().getId();
                if (productId == null || productId.equals(id)) balances.put(id, balance.getStockKg());
            }
        }
        for (var move : movements.locationBalanceMovements(locationId, productId, through, through.plusDays(1).atStartOfDay())) {
            if (legacy) {
                var signed = move.getType() == MovementType.STOCK_IN ? move.getWeightKg() : move.getWeightKg().negate();
                balances.merge(move.getProduct().getId(), signed.negate(), BigDecimal::add);
            }
            entry(activity, move.getBusinessDate(), move.getProduct().getId()).add(move);
        }
        // Newer counts supersede older counts for that product and business date.
        for (var snapshot : closings.findByLocationIdAndBusinessDateLessThanEqualOrderByIdAsc(locationId, to)) {
            var id = snapshot.getProduct().getId();
            if (snapshot.getStatus() != DailyStockClosing.Status.REJECTED
                    && (productId == null || productId.equals(id))) {
                entry(activity, snapshot.getBusinessDate(), id).snapshot = snapshot.getCountedKg();
            }
        }

        BigDecimal total = balances.values().stream().reduce(ZERO, BigDecimal::add);
        for (var before : activity.headMap(from).entrySet()) {
            total = apply(before.getKey(), before.getValue(), balances, total).closing();
        }
        var result = new ArrayList<Day>();
        for (var date = from; !date.isAfter(to); date = date.plusDays(1)) {
            var day = apply(date, activity.getOrDefault(date, Map.of()), balances, total);
            result.add(day);
            total = day.closing();
        }
        return List.copyOf(result);
    }

    private static Activity entry(Map<LocalDate, Map<Long, Activity>> activity, LocalDate date, Long productId) {
        return activity.computeIfAbsent(date, ignored -> new HashMap<>())
                .computeIfAbsent(productId, ignored -> new Activity());
    }

    private static Day apply(LocalDate date, Map<Long, Activity> activity, Map<Long, BigDecimal> balances,
                             BigDecimal opening) {
        BigDecimal in = ZERO, sold = ZERO, out = ZERO, closing = opening;
        boolean mismatch = false;
        for (var item : activity.entrySet()) {
            var product = item.getKey();
            var change = item.getValue();
            var previous = balances.getOrDefault(product, ZERO);
            var computed = previous.add(change.stockIn).subtract(change.sold).subtract(change.otherOut);
            var remaining = change.snapshot == null ? computed : change.snapshot;
            mismatch |= remaining.compareTo(computed) != 0;
            balances.put(product, remaining);
            in = in.add(change.stockIn);
            sold = sold.add(change.sold);
            out = out.add(change.otherOut);
            closing = closing.add(remaining.subtract(previous));
        }
        return new Day(date, opening, in, sold, out, closing, mismatch);
    }
}
