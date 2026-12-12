package com.smartstock.service;

import com.smartstock.model.*;
import com.smartstock.model.InventoryLossRequest.Cause;
import com.smartstock.repository.*;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import java.math.BigDecimal;
import java.math.RoundingMode;
import java.time.LocalDate;
import java.time.ZoneId;
import java.util.UUID;

@Service
public class InventoryLossService {
    private final InventoryLossRequestRepository requests;
    private final ProductRepository products;
    private final StockLocationRepository locations;
    private final LocationInventoryRepository inventory;
    private final StockLotRepository lots;
    private final StockLotService lotLedger;
    private final PhysicalStockAuditRepository audits;
    private final StockMovementRepository movements;
    private final BusinessDayGuard businessDays;

    public InventoryLossService(InventoryLossRequestRepository requests, ProductRepository products,
                                StockLocationRepository locations, LocationInventoryRepository inventory,
                                StockLotRepository lots, StockLotService lotLedger,
                                PhysicalStockAuditRepository audits, StockMovementRepository movements, BusinessDayGuard businessDays) {
        this.requests = requests;
        this.products = products;
        this.locations = locations;
        this.inventory = inventory;
        this.lots = lots;
        this.lotLedger = lotLedger;
        this.audits = audits;
        this.movements = movements;
        this.businessDays = businessDays;
    }

    @Transactional
    public void submitBatch(BatchDeliveryForm batch, String actor) {
        var lines = new java.util.TreeMap<Long, BatchDeliveryForm.Line>();
        for (var line : batch.getLines()) {
            if (line.getProductId() == null || lines.putIfAbsent(line.getProductId(), line) != null) {
                throw new IllegalArgumentException("Use one adjustment line per product in a batch.");
            }
        }
        for (var line : lines.values()) {
            Cause cause = switch (line.getCategory()) {
                case SPOILAGE -> Cause.SPOILAGE;
                case DAMAGE -> Cause.DAMAGE;
                case MISSING_STOCK -> Cause.UNEXPLAINED;
                case null, default -> throw new IllegalArgumentException("Choose a stock-out category.");
            };
            UUID key = UUID.nameUUIDFromBytes((batch.getRequestId() + ":" + line.getProductId())
                    .getBytes(java.nio.charset.StandardCharsets.UTF_8));
            submit(key, line.getProductId(), batch.getLocationId(), null, null, cause,
                    line.getWeightKg(), batch.getBusinessDate(), line.getReason(), actor);
        }
    }

    @Transactional
    public void submit(UUID key, Long productId, Long locationId, Long lotId, Long auditId, Cause cause,
                       BigDecimal kg, LocalDate date, String reason, String actor) {
        if (key == null || cause == null || kg == null || kg.signum() <= 0 || kg.scale() > 3
                || kg.precision() - kg.scale() > 11 || date == null
                || date.isAfter(LocalDate.now(ZoneId.of("Asia/Manila")))) {
            throw new IllegalArgumentException("Enter a valid date, cause, and positive weight.");
        }
        Product product = product(productId);
        StockLocation location = locations.findById(locationId)
                .filter(StockLocation::isActive).orElseThrow(() -> new IllegalArgumentException("Select an active location."));
        if (requests.existsByRequestKey(key.toString())) {
            throw new IllegalStateException("This adjustment has already been submitted.");
        }
        var balance = balance(product, location);
        StockLot lot = lotId == null ? null : lots.findById(lotId)
                .filter(l -> l.getProduct().getId().equals(productId))
                .orElseThrow(() -> new IllegalArgumentException("The lot must match the product."));
        if (cause == Cause.EXCESS && lot != null) {
            throw new IllegalArgumentException("Reconcile the acquisition details of excess stock after approval.");
        }
        PhysicalStockAudit audit = auditId == null ? null : audits.findById(auditId)
                .filter(a -> a.getStatus() == PhysicalStockAudit.Status.APPROVED
                        && a.getProduct().getId().equals(productId) && a.getLocation().getId().equals(locationId)
                        && a.getVarianceKg().abs().compareTo(kg) >= 0
                        && (cause == Cause.EXCESS ? a.getVarianceKg().signum() > 0 : a.getVarianceKg().signum() < 0))
                .orElseThrow(() -> new IllegalArgumentException("Select a matching approved audit variance."));
        if (audit == null && cause != Cause.EXCESS && (balance == null || kg.compareTo(balance.getStockKg()) > 0)) {
            throw new IllegalArgumentException("Insufficient stock for this adjustment.");
        }
        BigDecimal cost = lot == null ? product.getCostPerKg() : lot.getUnitCost();
        BigDecimal estimate = cause == Cause.EXCESS || cost == null ? BigDecimal.ZERO
                : kg.multiply(cost).setScale(2, RoundingMode.HALF_UP);
        requests.save(new InventoryLossRequest(product, location, lot, audit, key.toString(), cause, kg,
                date, required(reason), actor, balance, estimate));
    }

    @Transactional
    public void review(Long id, boolean approve, String note, String actor) {
        Product product = product(requests.productId(id)
                .orElseThrow(() -> new IllegalArgumentException("Adjustment not found.")));
        var request = requests.findLockedById(id).orElseThrow();
        if (request.getStatus() != InventoryLossRequest.Status.PENDING || request.getActor().equalsIgnoreCase(actor)) {
            throw new IllegalStateException("A different employee must review a pending adjustment.");
        }
        String reason = required(note);
        if (!approve || request.getReconciledAudit() != null) {
            request.review(approve, actor, reason, null, approve ? BigDecimal.ZERO : null);
            return;
        }
        StockLocation location = request.getLocation();
        LocationInventory balance = balance(product, location);
        if (!location.isActive() || !request.matches(balance)
                || audits.existsByLocationIdAndProductIdAndStatus(location.getId(), product.getId(),
                        PhysicalStockAudit.Status.PENDING)) {
            throw new IllegalStateException("Inventory changed or an audit is pending. Review the stock before resubmitting.");
        }
        boolean excess = request.getCause() == Cause.EXCESS;
        BigDecimal kg = request.getKg();
        if (balance == null) {
            balance = new LocationInventory(location, product);
        }
        businessDays.requireOpen(location, product, request.getBusinessDate());
        BigDecimal before = balance.getStockKg();
        BigDecimal delta = excess ? kg : kg.negate();
        balance.changeStock(delta);
        product.changeStock(delta);
        inventory.save(balance);

        StockMovement movement = new StockMovement(product, excess ? MovementType.STOCK_IN : MovementType.STOCK_OUT,
                kg, "Inventory adjustment #" + id + " (" + request.getCause() + ")");
        movement.assignCategory(switch (request.getCause()) {
            case EXCESS -> MovementCategory.STOCK_ADJUSTMENT;
            case DAMAGE -> MovementCategory.DAMAGE;
            case UNEXPLAINED -> MovementCategory.MISSING_STOCK;
            default -> MovementCategory.SPOILAGE;
        });
        movement.assignLocation(location);
        movement.assignBusinessDate(request.getBusinessDate());
        movements.save(movement);
        BigDecimal impact = BigDecimal.ZERO;
        if (!excess) {
            impact = request.getLot() == null
                    ? lotLedger.consume(balance, before, kg, movement, null, null).value()
                    : lotLedger.consumeIdentifiedLot(balance, request.getLot(), kg, movement);
            movement.captureInventoryLossTotal(impact);
        }
        request.review(true, actor, reason, movement, impact);
    }

    private LocationInventory balance(Product product, StockLocation location) {
        return inventory.findLockedByLocationAndProduct(location.getId(), product.getId()).orElse(null);
    }

    private Product product(Long id) {
        return products.findLockedById(id).orElseThrow(() -> new IllegalArgumentException("Product not found."));
    }

    private static String required(String text) {
        if (text == null || text.isBlank() || text.trim().length() > 255) {
            throw new IllegalArgumentException("Enter an explanation of up to 255 characters.");
        }
        return text.trim();
    }
}
