package com.smartstock.controller;

import jakarta.persistence.EntityManager;
import org.springframework.stereotype.Controller;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.ui.Model;
import org.springframework.web.bind.annotation.*;

@Controller
@RequestMapping("/inventory")
public class InventoryPortalController {
    private final EntityManager db;

    public InventoryPortalController(EntityManager db) {
        this.db = db;
    }

    @GetMapping("/{section:stock-in|distribution|remaining}")
    @Transactional(readOnly = true)
    public String inventory(@PathVariable String section, @RequestParam(defaultValue = "0") int page, Model model) {
        boolean remaining = section.equals("remaining");
        boolean incoming = section.equals("stock-in");
        // Internal transfers move balances between locations without changing company stock.
        String source = remaining
                ? " from LocationInventory m join m.product p join m.location l where m.stockKg <> 0"
                : " from StockMovement m join m.product p left join m.location l where " +
                  (incoming ? "m.type = com.smartstock.model.MovementType.STOCK_IN and " +
                          "(m.category is null or m.category <> com.smartstock.model.MovementCategory.STOCK_TRANSFER)"
                          : "m.type = com.smartstock.model.MovementType.STOCK_OUT and m.category = com.smartstock.model.MovementCategory.SALE");
        String weight = remaining ? "m.stockKg" : "m.weightKg";
        String totals = "select count(m), coalesce(sum(" + weight + "), 0), count(distinct l.id)";
        Object[] stats = db.createQuery(totals + source, Object[].class).getSingleResult();
        int size = 25;
        int last = (int) Math.max(0, ((long) stats[0] - 1) / size);
        int current = Math.max(0, Math.min(page, last));
        String columns = remaining ? "select p.name, l.name, m.stockKg, m.stockKg * p.costPerKg"
                : "select m.businessDate, m.recordedAt, m.id, m.reason, p.name, l.name, m.weightKg, m.supplierNameAtDelivery, m.totalPurchaseCost";
        String order = remaining ? " order by p.name, l.name, m.id" : " order by m.recordedAt desc, m.id desc";
        model.addAttribute("rows", db.createQuery(columns + source + order, Object[].class)
                .setFirstResult(current * size).setMaxResults(size).getResultList());
        model.addAttribute("stats", stats);
        model.addAttribute("page", current);
        model.addAttribute("last", last);
        model.addAttribute("incoming", incoming);
        model.addAttribute("remaining", remaining);
        model.addAttribute("title", remaining ? "Remaining" : incoming ? "Stock In" : "Distribution");
        return "inventory-portal";
    }
}
