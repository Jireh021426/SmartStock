package com.smartstock.service;

import com.smartstock.model.*;
import com.smartstock.repository.*;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;
import java.math.BigDecimal;
import java.math.RoundingMode;
import java.time.LocalDate;
import java.util.List;

/** Lot writes share the caller's transaction and product lock. */
@Service
@Transactional(propagation = Propagation.MANDATORY)
public class StockLotService {
    private final StockLotRepository lots;
    private final StockLotEntryRepository entries;
    private final ProductRepository products;
    private final LocationInventoryRepository inventory;

    public StockLotService(StockLotRepository lots, StockLotEntryRepository entries, ProductRepository products,
                           LocationInventoryRepository inventory) {
        this.lots = lots;
        this.entries = entries;
        this.products = products;
        this.inventory = inventory;
    }

    public void receiveDelivery(StockMovement movement, LocalDate expiration) {
        if (expiration != null && expiration.isBefore(movement.getBusinessDate())) {
            throw new IllegalArgumentException("Expiration cannot precede receipt.");
        }
        StockLot lot = lots.save(new StockLot(movement.getProduct(), movement, movement.getBusinessDate(),
                expiration, movement.getPurchaseCostPerKg(), null));
        record(lot, movement.getLocation(), null, movement, null, movement.getWeightKg());
    }

    @Transactional
    public void reconcileOpening(Long locationId, Long productId, BigDecimal kg, BigDecimal cost,
                                 LocalDate received, LocalDate expiration, String evidence, String actor) {
        products.findLockedById(productId).orElseThrow(() -> new IllegalArgumentException("Product not found."));
        LocationInventory balance = inventory.findLockedByLocationAndProduct(locationId, productId)
                .orElseThrow(() -> new IllegalArgumentException("No inventory balance at this location."));
        if (!balance.getLocation().isActive()) {
            throw new IllegalArgumentException("Select an active location.");
        }
        if (evidence == null || evidence.isBlank()) {
            throw new IllegalArgumentException("A supporting acquisition record is required.");
        }
        opening(balance, kg, cost, received, expiration, evidence.trim() + " (" + actor + ")");
    }

    private void opening(LocationInventory balance, BigDecimal kg, BigDecimal cost, LocalDate received,
                        LocalDate expiration, String evidence) {
        if (kg == null || cost == null || kg.signum() <= 0 || kg.scale() > 3 || cost.signum() <= 0 || cost.scale() > 2
                || cost.precision() - cost.scale() > 10 || received == null
                || received.isAfter(LocalDate.now(java.time.ZoneId.of("Asia/Manila")))
                || expiration != null && expiration.isBefore(received)
                || evidence == null || evidence.isBlank() || evidence.length() > 255) {
            throw new IllegalArgumentException("Enter documented acquisition details and a positive weight and cost.");
        }
        BigDecimal untracked = balance.getStockKg().subtract(sum(atLocation(balance)));
        if (kg.compareTo(untracked) > 0) {
            throw new IllegalArgumentException("Opening lot exceeds the unreconciled balance.");
        }
        StockLot lot = lots.save(new StockLot(balance.getProduct(), null, received, expiration, cost, evidence.trim()));
        record(lot, balance.getLocation(), null, null, null, kg);
    }

    public record Cost(BigDecimal value, BigDecimal legacyKg) {}

    public Cost consume(LocationInventory balance, BigDecimal before, BigDecimal kg,
                              StockMovement movement, Sale sale, StockTransfer transfer) {
        var positions = atLocation(balance);
        BigDecimal untracked = before.subtract(sum(positions));
        if (untracked.signum() < 0) {
            throw new IllegalStateException("Tracked lots exceed location stock. Reconcile inventory before posting.");
        }
        BigDecimal legacyKg = untracked.min(kg);
        BigDecimal remaining = kg.subtract(legacyKg);
        BigDecimal value = legacyKg.multiply(balance.getProduct().getCostPerKg());
        for (var position : positions) {
            if (remaining.signum() == 0) {
                break;
            }
            BigDecimal take = remaining.min(position.getRemaining());
            record(position.getLot(), balance.getLocation(), transfer, movement, sale, take.negate());
            if (transfer != null) {
                record(position.getLot(), null, transfer, movement, null, take);
            }
            remaining = remaining.subtract(take);
            value = value.add(take.multiply(position.getLot().getUnitCost()));
        }
        if (remaining.signum() != 0) {
            throw new IllegalStateException("Lot allocation did not cover the movement.");
        }
        if (sale != null) {
            sale.captureAllocatedCost(value.setScale(2, RoundingMode.HALF_UP), legacyKg);
        }
        return new Cost(value.setScale(2, RoundingMode.HALF_UP), legacyKg);
    }

    public BigDecimal consumeIdentifiedLot(LocationInventory balance, StockLot lot, BigDecimal kg,
                                           StockMovement movement) {
        var position = atLocation(balance).stream().filter(p -> p.getLot().getId().equals(lot.getId()))
                .findFirst().orElseThrow(() -> new IllegalArgumentException("The lot is not available at this location."));
        if (kg.compareTo(position.getRemaining()) > 0) {
            throw new IllegalArgumentException("Requested loss exceeds the remaining lot weight.");
        }
        record(lot, balance.getLocation(), null, movement, null, kg.negate());
        return kg.multiply(lot.getUnitCost()).setScale(2, RoundingMode.HALF_UP);
    }

    public BigDecimal receiveTransfer(StockTransfer transfer, StockLocation destination, StockMovement movement,
                                BigDecimal receivedKg, BigDecimal pendingBefore) {
        var positions = entries.inTransit(transfer.getId());
        BigDecimal legacy = pendingBefore.subtract(sum(positions));
        if (legacy.signum() < 0) {
            throw new IllegalStateException("Tracked lots exceed unresolved transfer stock.");
        }
        BigDecimal legacyKg = legacy.min(receivedKg);
        BigDecimal value = legacyKg.multiply(transfer.getProduct().getCostPerKg());
        BigDecimal remaining = receivedKg.subtract(legacyKg);
        for (var position : positions) {
            if (remaining.signum() == 0) {
                break;
            }
            BigDecimal take = remaining.min(position.getRemaining());
            value = value.add(take.multiply(position.getLot().getUnitCost()));
            record(position.getLot(), null, transfer, movement, null, take.negate());
            if (destination != null) {
                record(position.getLot(), destination, transfer, movement, null, take);
            }
            remaining = remaining.subtract(take);
        }
        if (remaining.signum() != 0) {
            throw new IllegalStateException("Transfer lot allocation did not cover the movement.");
        }
        return value.setScale(2, RoundingMode.HALF_UP);
    }

    private List<StockLotEntryRepository.Position> atLocation(LocationInventory balance) {
        return entries.atLocation(balance.getLocation().getId(), balance.getProduct().getId());
    }

    private BigDecimal sum(List<StockLotEntryRepository.Position> positions) {
        return positions.stream().map(StockLotEntryRepository.Position::getRemaining)
                .reduce(BigDecimal.ZERO, BigDecimal::add);
    }

    private void record(StockLot lot, StockLocation location, StockTransfer transfer,
                        StockMovement movement, Sale sale, BigDecimal kg) {
        entries.save(new StockLotEntry(lot, location, transfer, movement, sale, kg));
    }
}
