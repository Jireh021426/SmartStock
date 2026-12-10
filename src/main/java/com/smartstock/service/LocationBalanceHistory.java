package com.smartstock.service;

import com.smartstock.model.DailyStockClosing;
import com.smartstock.model.MovementCategory;
import com.smartstock.model.MovementType;
import com.smartstock.model.StockMovement;
import com.smartstock.repository.DailyStockClosingRepository;
import com.smartstock.repository.StockMovementRepository;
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

    public LocationBalanceHistory(StockMovementRepository movements, DailyStockClosingRepository closings) {
        this.movements = movements;
        this.closings = closings;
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
        for (var move : movements.locationBalanceMovements(locationId, productId, to, to.plusDays(1).atStartOfDay())) {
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

        var balances = new HashMap<Long, BigDecimal>();
        BigDecimal total = ZERO;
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
