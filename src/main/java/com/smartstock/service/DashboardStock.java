package com.smartstock.service;

import com.smartstock.repository.LocationInventoryRepository;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Service;

import java.math.BigDecimal;
import java.util.Map;
import java.util.stream.Collectors;

@Service
public class DashboardStock {
    private final LocationInventoryRepository balances;
    private final boolean includeLegacy;

    public DashboardStock(LocationInventoryRepository balances,
                          @Value("${smartstock.dashboard.include-legacy-stock:false}") boolean includeLegacy) {
        this.balances = balances;
        this.includeLegacy = includeLegacy;
    }

    public Map<String, BigDecimal> excludedBySku() {
        return includeLegacy ? Map.of() : balances.findByLocationCodeIgnoreCase("LEGACY").stream()
                .collect(Collectors.toMap(row -> row.getProduct().getSku(), row -> row.getStockKg(), BigDecimal::add));
    }

    public boolean includeLegacy() {
        return includeLegacy;
    }
}
