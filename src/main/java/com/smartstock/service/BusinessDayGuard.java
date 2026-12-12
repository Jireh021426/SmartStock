package com.smartstock.service;

import com.smartstock.model.DailyStockClosing;
import com.smartstock.model.Product;
import com.smartstock.model.StockLocation;
import com.smartstock.repository.DailyStockClosingRepository;
import org.springframework.stereotype.Service;
import java.time.LocalDate;
import java.time.ZoneId;

@Service
public class BusinessDayGuard {
    private final DailyStockClosingRepository closings;

    public BusinessDayGuard(DailyStockClosingRepository closings) {
        this.closings = closings;
    }

    public static LocalDate today() {
        return LocalDate.now(ZoneId.of("Asia/Manila"));
    }

    /** Check while holding the same product lock as closing approval and reopening. */
    public void requireOpen(StockLocation location, Product product, LocalDate date) {
        if (closings.existsByBusinessDateAndLocationIdAndProductIdAndStatusAndReopenedAtIsNull(
                date, location.getId(), product.getId(), DailyStockClosing.Status.APPROVED)
                || (!date.equals(today()) && closings.existsByBusinessDateAndLocationIdAndProductIdAndStatusAndReopenedAtIsNull(
                today(), location.getId(), product.getId(), DailyStockClosing.Status.APPROVED))) {
            throw new IllegalStateException("This stall and product have an approved closing. An authorized reopening is required.");
        }
    }
}
