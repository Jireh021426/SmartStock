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
        var daily = totals.isEmpty() ? java.util.Map.<String, List<SaleRepository.DailyDemand>>of()
                : sales.forecastDailyDemand(historyStart, today, historyStart.atStartOfDay(), today.atStartOfDay())
                        .stream().collect(java.util.stream.Collectors.groupingBy(SaleRepository.DailyDemand::getSku));

        List<ProductForecast> products = totals.stream().map(total -> {
            BigDecimal demand = total.getSoldKg().divide(WEEKS, 3, RoundingMode.HALF_UP);
            BigDecimal stock = total.getStockKg().subtract(excluded.getOrDefault(total.getSku(), BigDecimal.ZERO));
            BigDecimal shortfall = demand.subtract(stock).max(BigDecimal.ZERO);
            return new ProductForecast(total.getProductName(), total.getSku(),
                    stock, demand, shortfall, total.getSalesDays(),
                    profile(daily.getOrDefault(total.getSku(), List.of()), historyStart, today));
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

    private static DemandProfile profile(List<SaleRepository.DailyDemand> history, LocalDate first, LocalDate today) {
        var sold = new java.util.HashMap<LocalDate, BigDecimal>();
        history.forEach(day -> sold.put(day.getDate(), day.getKilograms()));
        var weeks = new java.util.ArrayList<BigDecimal>();
        for (int w = 0; w < HISTORY_WEEKS; w++) {
            LocalDate start = first.plusWeeks(w);
            weeks.add(start.datesUntil(start.plusWeeks(1)).map(day -> sold.getOrDefault(day, BigDecimal.ZERO))
                    .reduce(BigDecimal.ZERO, BigDecimal::add));
        }
        var weekdays = today.plusDays(1).datesUntil(today.plusDays(FORECAST_DAYS + 1)).flatMap(target -> {
            var sameWeekday = history.stream().filter(day -> day.getDate().getDayOfWeek() == target.getDayOfWeek()).toList();
            if (sameWeekday.size() < 3) return java.util.stream.Stream.<WeekdayDemand>empty();
            var average = sameWeekday.stream().map(SaleRepository.DailyDemand::getKilograms)
                    .reduce(BigDecimal.ZERO, BigDecimal::add).divide(WEEKS, 3, RoundingMode.HALF_UP);
            return java.util.stream.Stream.of(new WeekdayDemand(target, average));
        }).toList();
        return new DemandProfile(weeks.stream().min(BigDecimal::compareTo).orElseThrow(),
                weeks.stream().max(BigDecimal::compareTo).orElseThrow(), weekdays);
    }

    public record WeekdayDemand(LocalDate date, BigDecimal kilograms) {}

    public record DemandProfile(BigDecimal minWeek, BigDecimal maxWeek, List<WeekdayDemand> weekdays) {}

    public record Forecast(LocalDate historyStart, LocalDate historyEnd, LocalDate start, LocalDate end,
                           BigDecimal projectedSales, BigDecimal projectedDemandKg, long productsWithShortfall,
                           List<ProductForecast> products) {}

    public record ProductForecast(String productName, String sku, BigDecimal stockKg,
                                  BigDecimal demandKg, BigDecimal shortfallKg, long salesDays, DemandProfile profile) {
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
