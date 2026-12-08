package com.smartstock.service;

import com.smartstock.model.InventoryMovementView;
import com.smartstock.model.MovementType;
import com.smartstock.model.StockMovement;
import jakarta.persistence.EntityManager;
import jakarta.persistence.TypedQuery;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.util.*;
import java.util.stream.Collectors;

@Service
public class InventoryHistoryService {
    private static final String TRANSACTION_KEY = "case when m.batch.id is null then -m.id else m.batch.id end";
    private final EntityManager entityManager;

    public InventoryHistoryService(EntityManager entityManager) {
        this.entityManager = entityManager;
    }

    public record Filters(LocalDate from, LocalDate to, MovementType type, Long supplierId, Long locationId,
                          String product, String receipt) {}

    public record Summary(long stockIn, long supplierDeliveries, long stockOut, long movements, BigDecimal receivedKg) {}

    public record Transaction(Long key, List<InventoryMovementView> lines, int productCount,
                              BigDecimal totalWeight, BigDecimal purchaseCost, BigDecimal lossValue) {
        public InventoryMovementView header() { return lines.getFirst(); }
    }

    public record History(List<Transaction> transactions, List<InventoryMovementView> movements,
                          Summary summary, long records, int page, int pages) {}

    @Transactional(readOnly = true)
    public History search(Filters filters, boolean grouped, boolean financials, int requestedPage, int size) {
        Map<String, Object> parameters = new LinkedHashMap<>();
        List<String> conditions = new ArrayList<>();
        addFilter(conditions, parameters, "fromDate", filters.from(),
                "coalesce(m.businessDate, cast(m.recordedAt as LocalDate)) >= :fromDate");
        addFilter(conditions, parameters, "toDate", filters.to(),
                "coalesce(m.businessDate, cast(m.recordedAt as LocalDate)) <= :toDate");
        addFilter(conditions, parameters, "type", filters.type(), "m.type = :type");
        addFilter(conditions, parameters, "locationId", filters.locationId(), "m.location.id = :locationId");
        addFilter(conditions, parameters, "product", searchText(filters.product()),
                "(locate(:product, lower(m.product.name)) > 0 or locate(:product, lower(m.product.sku)) > 0)");
        if (financials) {
            addFilter(conditions, parameters, "supplierId", filters.supplierId(), "m.supplier.id = :supplierId");
            addFilter(conditions, parameters, "receipt", searchText(filters.receipt()),
                    "locate(:receipt, lower(m.deliveryReceiptNumber)) > 0");
        }
        String from = " from StockMovement m" + (conditions.isEmpty() ? "" : " where " + String.join(" and ", conditions));
        String key = grouped ? "(" + TRANSACTION_KEY + ")" : "-m.id";
        String stockIn = "m.type = com.smartstock.model.MovementType.STOCK_IN";
        String stockOut = "m.type = com.smartstock.model.MovementType.STOCK_OUT";
        String statsQuery = "select count(distinct " + key + "), count(m), "
                + countTransactions(stockIn) + ", "
                + countTransactions(stockIn + " and (m.supplier.id is not null or m.supplierNameAtDelivery is not null)") + ", "
                + countTransactions(stockOut) + ", "
                + "coalesce(sum(case when " + stockIn + " then m.weightKg else 0 end), 0)" + from;
        Object[] stats = bind(entityManager.createQuery(statsQuery, Object[].class), parameters).getSingleResult();
        Summary summary = new Summary((long) stats[2], financials ? (long) stats[3] : 0,
                (long) stats[4], (long) stats[1], (BigDecimal) stats[5]);
        long records = (long) stats[0];
        int pages = (int) ((records + size - 1) / size);
        int page = Math.min(Math.max(0, requestedPage), Math.max(0, pages - 1));
        if (records == 0) {
            return new History(List.of(), List.of(), summary, 0, page, pages);
        }

        String keyQuery = "select " + key + ", max(m.recordedAt), max(m.id)" + from
                + " group by " + key + " order by max(m.recordedAt) desc, max(m.id) desc";
        List<Long> keys = bind(entityManager.createQuery(keyQuery, Object[].class), parameters)
                .setFirstResult(page * size).setMaxResults(size).getResultList().stream()
                .map(row -> (Long) row[0]).toList();
        List<Long> batchIds = new ArrayList<>(List.of(0L));
        List<Long> movementIds = new ArrayList<>(List.of(0L));
        keys.forEach(id -> { if (id > 0) batchIds.add(id); else movementIds.add(-id); });
        List<StockMovement> rows = entityManager.createQuery("""
                select m from StockMovement m join fetch m.product
                left join fetch m.batch left join fetch m.location left join fetch m.supplier
                where m.batch.id in :batchIds or m.id in :movementIds
                order by m.id
                """, StockMovement.class)
                .setParameter("batchIds", batchIds).setParameter("movementIds", movementIds).getResultList();
        Map<Long, List<StockMovement>> byKey = rows.stream().collect(Collectors.groupingBy(m ->
                grouped && m.getBatch() != null ? m.getBatch().getId() : -m.getId()));
        List<Transaction> transactions = keys.stream().filter(byKey::containsKey)
                .map(id -> toTransaction(id, byKey.get(id), financials)).toList();
        return new History(transactions, transactions.stream().flatMap(tx -> tx.lines().stream()).toList(),
                summary, records, page, pages);
    }

    private static String countTransactions(String condition) {
        return "count(distinct case when " + condition + " then (" + TRANSACTION_KEY + ") end)";
    }

    private static <T> TypedQuery<T> bind(TypedQuery<T> query, Map<String, Object> parameters) {
        parameters.forEach(query::setParameter);
        return query;
    }

    private static void addFilter(List<String> clauses, Map<String, Object> parameters,
                                  String name, Object value, String clause) {
        if (value != null) {
            clauses.add(clause);
            parameters.put(name, value);
        }
    }

    private static String searchText(String text) {
        return text == null || text.isBlank() ? null : text.strip().toLowerCase(Locale.ROOT);
    }

    private static Transaction toTransaction(Long key, List<StockMovement> rows, boolean financials) {
        List<InventoryMovementView> lines = rows.stream().map(m -> new InventoryMovementView(
                m.getId(), m.getProduct().getName(), m.getType(), m.getWeightKg(), m.getReason(), m.getRecordedAt(),
                financials ? m.getPurchaseCostPerKg() : null, financials ? m.getTotalPurchaseCost() : null,
                financials ? m.getAverageCostAfter() : null, financials ? m.getInventoryLossValue() : null,
                m.getBusinessDate(), financials ? m.getSupplierNameAtDelivery() : null,
                financials ? m.getDeliveryReceiptNumber() : null, m.getProduct().getSku(),
                m.getLocation() == null ? null : m.getLocation().getName(), m.getCategory(),
                m.getBatch() == null ? null : m.getBatch().getRecordedBy())).toList();
        return new Transaction(key, lines, (int) rows.stream().map(m -> m.getProduct().getId()).distinct().count(),
                lines.stream().map(InventoryMovementView::weightKg).reduce(BigDecimal.ZERO, BigDecimal::add),
                lines.stream().map(InventoryMovementView::totalPurchaseCost).filter(Objects::nonNull)
                        .reduce(BigDecimal::add).orElse(null),
                lines.stream().map(InventoryMovementView::inventoryLossValue).filter(Objects::nonNull)
                        .reduce(BigDecimal::add).orElse(null));
    }
}
