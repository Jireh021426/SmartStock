package com.smartstock.service;

import com.smartstock.repository.SaleRepository;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.math.BigDecimal;
import java.math.RoundingMode;
import java.time.LocalDate;
import java.time.ZoneId;
import java.util.Comparator;
import java.util.List;

@Service
public class DashboardForecastService {

    private static final ZoneId BUSINESS_ZONE = ZoneId.of("Asia/Manila");
    private static final int FORECAST_DAYS = 7;
    private static final int HISTORY_WEEKS = 4;
    private static final BigDecimal WEEKS = BigDecimal.valueOf(HISTORY_WEEKS);

    private final SaleRepository sales;

    private final DashboardStock dashboardStock;

    public DashboardForecastService(SaleRepository sales, DashboardStock dashboardStock) {
        this.sales = sales;
        this.dashboardStock = dashboardStock;
    }

    @Transactional(readOnly = true)
    public Forecast currentForecast() {
        LocalDate today = LocalDate.now(BUSINESS_ZONE);
        LocalDate historyStart = today.minusWeeks(HISTORY_WEEKS);
        var totals = sales.forecastSales(historyStart, today, historyStart.atStartOfDay(), today.atStartOfDay())
                .stream().filter(row -> row.getSalesDays() >= 8
                        && !row.getLastSaleDate().isBefore(row.getFirstSaleDate().plusDays(14))).toList();
        var excluded = dashboardStock.excludedBySku();

        List<ProductForecast> products = totals.stream().map(total -> {
            BigDecimal demand = total.getSoldKg().divide(WEEKS, 3, RoundingMode.HALF_UP);
            BigDecimal stock = total.getStockKg().subtract(excluded.getOrDefault(total.getSku(), BigDecimal.ZERO));
            BigDecimal shortfall = demand.subtract(stock).max(BigDecimal.ZERO);
            return new ProductForecast(total.getProductName(), total.getSku(),
                    stock, demand, shortfall);
        }).sorted(Comparator.comparing(ProductForecast::shortfallKg).reversed()
                .thenComparing(ProductForecast::productName, String.CASE_INSENSITIVE_ORDER)
                .thenComparing(ProductForecast::sku)).toList();

        BigDecimal projectedSales = totals.stream().map(SaleRepository.ProductSalesTotal::getSalesTotal)
                .reduce(BigDecimal.ZERO, BigDecimal::add).divide(WEEKS, 2, RoundingMode.HALF_UP);
        BigDecimal projectedDemand = products.stream().map(ProductForecast::demandKg)
                .reduce(BigDecimal.ZERO, BigDecimal::add);
        long productsWithShortfall = products.stream().filter(product -> product.shortfallKg().signum() > 0).count();

        return new Forecast(historyStart, today.minusDays(1), today.plusDays(1), today.plusDays(FORECAST_DAYS),
                projectedSales, projectedDemand, productsWithShortfall, products);
    }

    public record Forecast(LocalDate historyStart, LocalDate historyEnd, LocalDate start, LocalDate end,
                           BigDecimal projectedSales, BigDecimal projectedDemandKg, long productsWithShortfall,
                           List<ProductForecast> products) {}

    public record ProductForecast(String productName, String sku, BigDecimal stockKg,
                                  BigDecimal demandKg, BigDecimal shortfallKg) {
        public BigDecimal daysOfStock() {
            return demandKg.signum() == 0 ? null
                    : stockKg.multiply(BigDecimal.valueOf(FORECAST_DAYS)).divide(demandKg, 1, RoundingMode.HALF_UP);
        }

        public boolean possibleOverstock() {
            return demandKg.signum() > 0
                    && stockKg.multiply(BigDecimal.valueOf(FORECAST_DAYS)).compareTo(demandKg.multiply(BigDecimal.valueOf(30))) > 0;
        }
    }
}
