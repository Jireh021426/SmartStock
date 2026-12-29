
package com.smartstock.service;

import com.smartstock.model.*;
import com.smartstock.repository.*;

import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import org.springframework.data.domain.Page;
import org.springframework.data.domain.Pageable;
import org.springframework.data.domain.PageRequest;

import java.math.BigDecimal;
import java.math.RoundingMode;
import java.time.LocalDate;
import java.time.ZoneId;
import java.util.Comparator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

@Service
public class InventoryService {

    private static final ZoneId BUSINESS_ZONE =
            ZoneId.of("Asia/Manila");

    private final SupplierRepository suppliers;
    private final ProductRepository products;
    private final StockMovementRepository movements;
    private final StockLocationRepository locations;
    private final LocationInventoryRepository locationInventories;
    private final InventoryBatchRepository batches;
    private final SupplierPayableService supplierPayables;
    private final StockLotService stockLots;
    private final BusinessDayGuard businessDays;

    public InventoryService(
            SupplierRepository suppliers,
            ProductRepository products,
            StockMovementRepository movements,
            StockLocationRepository locations,
            LocationInventoryRepository locationInventories,
            InventoryBatchRepository batches,
            SupplierPayableService supplierPayables, StockLotService stockLots, BusinessDayGuard businessDays) {

        this.suppliers = suppliers;
        this.products = products;
        this.movements = movements;
        this.locations = locations;
        this.locationInventories = locationInventories;
        this.batches = batches;
        this.supplierPayables = supplierPayables;
        this.stockLots = stockLots;
        this.businessDays = businessDays;
    }

    @Transactional(readOnly = true)
    public List<StockMovement> history() {
        return movements.findAllByOrderByRecordedAtDescIdDesc();
    }

    @Transactional(readOnly = true)
    public Page<StockMovement> history(Pageable pageable) {
        return movements.findAllByOrderByRecordedAtDescIdDesc(pageable);
    }

    @Transactional(readOnly = true)
    public long totalMovements() {
        return movements.count();
    }

    @Transactional(readOnly = true)
    public long countByType(MovementType type) {
        return movements.countByType(type);
    }

    public record PurchaseSuggestion(String costPerKg, String supplier, LocalDate businessDate, boolean fallback) {}

    @Transactional(readOnly = true)
    public PurchaseSuggestion suggestPurchaseCost(Long productId, Long supplierId, LocalDate businessDate) {
        return movements.purchaseHistory(productId, supplierId == null ? 0L : supplierId, businessDate, PageRequest.of(0, 1))
                .stream().findFirst().map(movement -> {
                    Supplier supplier = movement.getSupplier();
                    String name = movement.getSupplierNameAtDelivery();
                    return new PurchaseSuggestion(movement.getPurchaseCostPerKg().toPlainString(),
                            name != null || supplier == null ? name : supplier.getName(),
                            movement.getBusinessDate(),
                            supplierId != null && (supplier == null || !supplierId.equals(supplier.getId())));
                }).orElse(null);
    }

    @Transactional(readOnly = true)
    public java.util.List<StockMovement> dailyDeliveries(LocalDate day) {
        return movements.deliveriesForDay(day);
    }

    @Transactional(readOnly = true)
    public Map<Long, BigDecimal> locationStock(Long locationId) {
        Map<Long, BigDecimal> balances = new LinkedHashMap<>();
        locationInventories.findByLocationId(locationId).forEach(
                balance -> balances.put(balance.getProduct().getId(), balance.getStockKg()));
        return balances;
    }

    @Transactional
    public void recordBatchDelivery(BatchDeliveryForm batch, String recordedBy) {
        if (batch.getLines().isEmpty()) {
            throw new IllegalArgumentException("Enter at least one product line");
        }
        String requestId = batch.getRequestId().toString();
        if (batches.existsByRequestId(requestId)) {
            throw new IllegalStateException("This batch was already recorded. Check Stock History before retrying.");
        }
        InventoryBatch persistedBatch = batches.saveAndFlush(new InventoryBatch(requestId, recordedBy));
        // Resolve new products inside the same transaction as the stock movements.
        Map<BatchDeliveryForm.Line, Long> resolvedIds = new java.util.IdentityHashMap<>();
        for (var line : batch.getLines()) {
            String name = line.getNewProductName();
            if (name != null && !name.isBlank()) {
                if (batch.getType() != MovementType.STOCK_IN || line.getProductId() != null)
                    throw new IllegalArgumentException("New products are only allowed for Stock In");
                name = name.trim();
                BigDecimal cost = line.getPurchaseCostPerKg();
                if (name.length() > 255 || cost == null || cost.signum() <= 0 || cost.scale() > 2 || cost.add(BigDecimal.TEN).compareTo(new BigDecimal("9999999999.99")) > 0)
                    throw new IllegalArgumentException("Invalid new product name or purchase cost");
                var existing = products.findAllByNameIgnoreCase(name);
                if (existing.size() > 1) throw new IllegalArgumentException("Multiple products match: " + name);
                Product product;
                if (existing.isEmpty()) {
                    String sku = "AUTO-" + java.util.UUID.nameUUIDFromBytes(name.toLowerCase(java.util.Locale.ROOT).getBytes(java.nio.charset.StandardCharsets.UTF_8));
                    product = new ChickenPart(sku, name, cost.add(BigDecimal.TEN), new BigDecimal("5.000"));
                    product.setCostPerKg(cost);
                    product = products.saveAndFlush(product);
                } else { product = existing.get(0); }
                resolvedIds.put(line, product.getId());
            }
            if (!resolvedIds.containsKey(line)) {
                if (line.getProductId() == null) throw new IllegalArgumentException("Select a product");
                resolvedIds.put(line, line.getProductId());
            }
        }
        // Acquire product locks in the same order for concurrent deliveries.
        for (var line : batch.getLines().stream()
                .sorted(Comparator.comparing(resolvedIds::get)).toList()) {
            MovementForm movement = new MovementForm();
            movement.setType(batch.getType());
            movement.setProductId(resolvedIds.get(line));
            movement.setWeightKg(line.getWeightKg());
            movement.setBusinessDate(batch.getBusinessDate());
            movement.setLocationId(batch.getLocationId());
            if (batch.getType() == MovementType.STOCK_IN) {
                movement.setPurchaseCostPerKg(line.getPurchaseCostPerKg());
                movement.setSupplierId(batch.getSupplierId());
                movement.setExpirationDate(batch.getExpirationDate());
                movement.setDeliveryReceiptNumber(batch.getDeliveryReceiptNumber());
                movement.setReason("Supplier delivery " + batch.getDeliveryReceiptNumber());
            } else {
                movement.setCategory(line.getCategory());
                movement.setReason(line.getReason());
            }
            record(movement, persistedBatch);
        }
        if (batch.getType() == MovementType.STOCK_IN && batch.isCreditPurchase()) {
            BigDecimal total = batch.getLines().stream()
                    .map(line -> line.getWeightKg().multiply(line.getPurchaseCostPerKg()))
                    .reduce(BigDecimal.ZERO, BigDecimal::add);
            supplierPayables.recordPurchase(batch, total, recordedBy);
        }
    }

    @Transactional
    public void record(MovementForm form) {
        record(form, null);
    }

    private void record(MovementForm form, InventoryBatch batch) {

        if (form == null ||
                form.getProductId() == null ||
                form.getLocationId() == null ||
                form.getType() == null ||
                form.getBusinessDate() == null ||
                form.getWeightKg() == null ||
                form.getWeightKg().signum() <= 0 ||
                form.getWeightKg().scale() > 3 ||
                form.getReason() == null ||
                form.getReason().isBlank() ||
                form.getReason().trim().length() > 255) {

            throw new IllegalArgumentException(
                    "Enter a valid product, location, business date, " +
                    "movement, weight and reason");
        }

        LocalDate businessDate = form.getBusinessDate();

        if (businessDate.isAfter(LocalDate.now(BUSINESS_ZONE))) {
            throw new IllegalArgumentException(
                    "Business date cannot be in the future");
        }

        BigDecimal weight = form.getWeightKg().setScale(3);

        // Lock product first to serialize inventory changes.
        Product product = products
                .findLockedById(form.getProductId())
                .orElseThrow(() ->
                        new IllegalArgumentException(
                                "Product not found"));

        StockLocation location = locations
                .findById(form.getLocationId())
                .orElseThrow(() ->
                        new IllegalArgumentException(
                                "Stock location not found"));

        if (!location.isActive()) {
            throw new IllegalArgumentException(
                    "Cannot record inventory at an inactive location");
        }

        businessDays.requireOpen(location, product, businessDate);
        LocationInventory balance = locationInventories
                .findLockedByLocationAndProduct(
                        location.getId(),
                        product.getId())
                .orElse(null);

        if (form.getType() == MovementType.STOCK_IN) {

            // Validate supplier and receipt BEFORE adjusting stock balances.
            if (form.getSupplierId() == null) {
                throw new IllegalArgumentException("Select a supplier for stock-in");
            }
            Supplier supplier = suppliers.findById(form.getSupplierId())
                    .orElseThrow(() -> new IllegalArgumentException("Supplier not found"));
            if (!supplier.isActive()) {
                throw new IllegalArgumentException("Supplier is inactive");
            }
            String receiptNumber = form.getDeliveryReceiptNumber();
            if (receiptNumber == null || receiptNumber.isBlank()
                    || receiptNumber.trim().length() > 80) {
                throw new IllegalArgumentException("Delivery receipt number must contain 1-80 characters");
            }

            BigDecimal incomingCost =
                    form.getPurchaseCostPerKg();

            if (incomingCost == null ||
                    incomingCost.signum() <= 0 ||
                    incomingCost.scale() > 2) {

                throw new IllegalArgumentException(
                        "Stock-in requires a positive purchase cost per kg");
            }

            BigDecimal existingKg = product.getStockKg();
            BigDecimal existingCost = product.getCostPerKg();

            if (existingKg == null ||
                    existingKg.signum() < 0 ||
                    existingCost == null ||
                    existingCost.signum() < 0) {

                throw new IllegalStateException(
                        "Existing inventory quantity or cost is invalid");
            }

            if (existingKg.signum() > 0 &&
                    existingCost.signum() == 0) {

                throw new IllegalStateException(
                        "Set the existing inventory purchase cost " +
                        "before adding stock");
            }

            if (balance == null) {
                balance = new LocationInventory(
                        location,
                        product
                );
            }

            BigDecimal existingValue =
                    existingKg.multiply(existingCost);

            BigDecimal incomingValue =
                    weight.multiply(incomingCost);

            BigDecimal newTotalKg =
                    existingKg.add(weight);

            BigDecimal averageCost =
                    existingValue.add(incomingValue)
                            .divide(
                                    newTotalKg,
                                    2,
                                    RoundingMode.HALF_UP
                            );

            balance.changeStock(weight);
            product.changeStock(weight);
            product.setCostPerKg(averageCost);

            locationInventories.save(balance);

            StockMovement movement = new StockMovement(
                    product,
                    MovementType.STOCK_IN,
                    weight,
                    form.getReason().trim()
            );

            movement.assignLocation(location);
            movement.assignSupplierDelivery(supplier, receiptNumber);
            movement.assignCategory(MovementCategory.PURCHASE);

            // Record the actual business date separately
            // from the timestamp when the user submitted it.
            movement.assignBusinessDate(businessDate);

            movement.setPurchaseDetails(
                    incomingCost,
                    averageCost
            );

            movement.assignBatch(batch);
            movements.save(movement);
            stockLots.receiveDelivery(movement, form.getExpirationDate());

        } else if (form.getType() == MovementType.STOCK_OUT) {

            MovementCategory category =
                    form.getCategory();

            if (category != MovementCategory.SPOILAGE &&
                    category != MovementCategory.DAMAGE &&
                    category != MovementCategory.MISSING_STOCK) {

                throw new IllegalArgumentException(
                        "Select spoilage, damage or missing stock " +
                        "for manual stock-out");
            }

            if (balance == null) {
                throw new IllegalArgumentException(
                        "No inventory exists for this product at " +
                        location.getName());
            }

            if (balance.getStockKg().compareTo(weight) < 0) {
                throw new IllegalArgumentException(
                        "Insufficient stock at " +
                        location.getName() +
                        ". Available: " +
                        balance.getStockKg() + " kg");
            }

            BigDecimal existingCost =
                    product.getCostPerKg();

            if (existingCost == null ||
                    existingCost.signum() <= 0) {

                throw new IllegalStateException(
                        "Set a valid inventory purchase cost " +
                        "before recording stock loss");
            }

            balance.changeStock(weight.negate());
            product.changeStock(weight.negate());

            locationInventories.save(balance);

            StockMovement movement = new StockMovement(
                    product,
                    MovementType.STOCK_OUT,
                    weight,
                    form.getReason().trim()
            );

            movement.assignLocation(location);
            movement.assignCategory(category);
            movement.assignBusinessDate(businessDate);
            movements.save(movement);
            BigDecimal lossValue = stockLots.consume(balance, balance.getStockKg().add(weight),
                    weight, movement, null, null).value();
            movement.captureInventoryLossTotal(lossValue);

            movement.assignBatch(batch);
            movements.save(movement);

        } else {
            throw new IllegalArgumentException(
                    "Unsupported stock movement type");
        }
    }
}
