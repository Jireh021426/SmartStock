
package com.smartstock.controller;

import com.smartstock.model.BatchDeliveryForm;
import com.smartstock.model.MovementForm;
import com.smartstock.model.MovementType;
import com.smartstock.model.StockLocation;

import com.smartstock.repository.StockLocationRepository;

import com.smartstock.service.InventoryHistoryService;
import com.smartstock.service.InventoryService;
import com.smartstock.service.ProductService;
import com.smartstock.service.SupplierService;

import jakarta.validation.Valid;

import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.format.annotation.DateTimeFormat;
import org.springframework.http.ResponseEntity;
import org.springframework.security.core.Authentication;
import org.springframework.stereotype.Controller;
import org.springframework.ui.Model;
import org.springframework.validation.BindingResult;
import org.springframework.web.bind.annotation.*;

import java.util.List;
import java.util.Map;
import java.math.BigDecimal;
import java.time.LocalDate;

@Controller
@RequestMapping("/inventory")
public class InventoryController {

    private final SupplierService suppliers;
    private final InventoryHistoryService history;
    private final InventoryService inventory;
    private final ProductService products;
    private final StockLocationRepository locations;
    private final com.smartstock.service.InventoryLossService losses;

    public InventoryController(
            InventoryService inventory,
            InventoryHistoryService history,
            SupplierService suppliers,
            ProductService products,
            StockLocationRepository locations, com.smartstock.service.InventoryLossService losses) {

        this.inventory = inventory;
        this.history = history;
        this.suppliers = suppliers;
        this.products = products;
        this.locations = locations;
        this.losses = losses;
    }

    @GetMapping
    public String history(
            @RequestParam(defaultValue = "0") int page,
            @RequestParam(defaultValue = "10") int size,
            @RequestParam(defaultValue = "grouped") String view,
            @RequestParam(required = false) @DateTimeFormat(iso = DateTimeFormat.ISO.DATE) LocalDate from,
            @RequestParam(required = false) @DateTimeFormat(iso = DateTimeFormat.ISO.DATE) LocalDate to,
            @RequestParam(required = false) MovementType type,
            @RequestParam(required = false) Long supplierId,
            @RequestParam(required = false) Long locationId,
            @RequestParam(required = false) String product,
            @RequestParam(required = false) String receipt,
            Model model, Authentication authentication) {
        boolean admin = hasRole(authentication, "ADMIN");
        boolean financials = admin || hasRole(authentication, "MANAGER") || hasRole(authentication, "AUDITOR");
        boolean grouped = !"individual".equals(view);
        List<Integer> pageSizes = List.of(5, 10, 25, 50);
        int pageSize = pageSizes.contains(size) ? size : 10;
        var filters = new InventoryHistoryService.Filters(from, to, type,
                financials ? supplierId : null, locationId, product, financials ? receipt : null);
        var result = history.search(filters, grouped, financials, page, pageSize);

        model.addAttribute("filters", filters);
        model.addAttribute("grouped", grouped);
        model.addAttribute("historyView", grouped ? "grouped" : "individual");
        model.addAttribute("transactions", result.transactions());
        model.addAttribute("movements", result.movements());
        model.addAttribute("summary", result.summary());
        model.addAttribute("currentPage", result.page());
        model.addAttribute("totalPages", result.pages());
        model.addAttribute("pageSize", pageSize);
        model.addAttribute("pageSizes", pageSizes);
        model.addAttribute("totalMovements", result.records());
        int windowStart = Math.max(0, Math.min(result.page() - 3, result.pages() - 7));
        model.addAttribute("pageNumbers", java.util.stream.IntStream.range(
                windowStart, Math.min(result.pages(), windowStart + 7)).boxed().toList());
        model.addAttribute("showingStart", result.records() == 0 ? 0 : result.page() * pageSize + 1);
        model.addAttribute("showingEnd", Math.min((result.page() + 1L) * pageSize, result.records()));
        model.addAttribute("canSeeInventoryFinancials", financials);
        model.addAttribute("canRecordMovement", admin);
        model.addAttribute("historyLocations", locations.findAll(org.springframework.data.domain.Sort.by("name")));
        if (financials) {
            model.addAttribute("historySuppliers", suppliers.allSuppliers());
        }
        return "inventory";
    }

    @GetMapping("/purchase-suggestion")
    @ResponseBody
    public ResponseEntity<InventoryService.PurchaseSuggestion> purchaseSuggestion(
            @RequestParam Long productId,
            @RequestParam(required = false) Long supplierId,
            @RequestParam @DateTimeFormat(iso = DateTimeFormat.ISO.DATE) LocalDate businessDate) {
        var suggestion = inventory.suggestPurchaseCost(productId, supplierId, businessDate);
        return suggestion == null ? ResponseEntity.noContent().build() : ResponseEntity.ok(suggestion);
    }

    @GetMapping("/location-stock")
    @ResponseBody
    public Map<Long, BigDecimal> locationStock(@RequestParam Long locationId) {
        return inventory.locationStock(locationId);
    }

    private boolean hasRole(
            Authentication authentication,
            String role) {

        if (authentication == null ||
                !authentication.isAuthenticated()) {
            return false;
        }

        return authentication.getAuthorities()
                .stream()
                .anyMatch(authority ->
                        ("ROLE_" + role).equals(
                                authority.getAuthority()));
    }

    private void loadFormOptions(Model model) {
        model.addAttribute("suppliers", suppliers.activeSuppliers());

        model.addAttribute(
                "products",
                products.findAll());

        List<StockLocation> activeLocations =
                locations.findByActiveTrueOrderByNameAsc();

        model.addAttribute(
                "locations",
                activeLocations);
    }

    @GetMapping("/new")
    public String form(
            @RequestParam(required = false) Long productId,
            @RequestParam(required = false) MovementType type,
            Model model) {

        BatchDeliveryForm batch = new BatchDeliveryForm();
        batch.setType(type == null ? MovementType.STOCK_IN : type);
        BatchDeliveryForm.Line line = new BatchDeliveryForm.Line();
        line.setProductId(productId);
        batch.getLines().add(line);
        model.addAttribute("batchDelivery", batch);
        return batchView(batch, model);
    }

    @PostMapping("/batch-delivery")
    public String saveBatchDelivery(
            @Valid @ModelAttribute("batchDelivery") BatchDeliveryForm form,
            BindingResult result,
            Model model, Authentication authentication,
            org.springframework.web.servlet.mvc.support.RedirectAttributes redirect) {
        validateBatchFields(form, result);
        if (!result.hasErrors()) {
            try {
                if (form.getType() == MovementType.STOCK_OUT) {
                    losses.submitBatch(form, authentication.getName());
                    return "redirect:/inventory-loss";
                }
                inventory.recordBatchDelivery(form, authentication.getName());
                if (form.isWorkflow()) {
                    redirect.addFlashAttribute("deliverySaved", true);
                    return "redirect:/inventory/new";
                }
                return "redirect:/inventory";
            } catch (IllegalArgumentException | IllegalStateException ex) {
                model.addAttribute("error", ex.getMessage());
            } catch (DataIntegrityViolationException ex) {
                model.addAttribute("error", "The batch could not be saved. Check Stock History before retrying.");
            }
        }
        return batchView(form, model);
    }

    private String batchView(BatchDeliveryForm form, Model model) {
        if (form.getLines().isEmpty()) {
            form.getLines().add(new BatchDeliveryForm.Line());
        }
        model.addAttribute("stockIn", form.getType() != MovementType.STOCK_OUT);
        loadFormOptions(model);
        if (form.getType() != MovementType.STOCK_OUT) {
            LocalDate today = LocalDate.now(java.time.ZoneId.of("Asia/Manila"));
            model.addAttribute("workflowDay", today);
            model.addAttribute("deliveryLines", inventory.dailyDeliveries(today));
        }
        return "batch-delivery-form";
    }

    private void validateBatchFields(BatchDeliveryForm form, BindingResult result) {
        if (result.hasFieldErrors("type")) {
            return;
        }
        boolean stockIn = form.getType() == MovementType.STOCK_IN;
        if (stockIn && form.getSupplierId() == null && !result.hasFieldErrors("supplierId")) {
            result.rejectValue("supplierId", "required", "Select an active supplier");
        }
        if (stockIn && (form.getDeliveryReceiptNumber() == null || form.getDeliveryReceiptNumber().isBlank())) {
            result.rejectValue("deliveryReceiptNumber", "required", "Enter a delivery receipt or invoice number");
        }
        for (int i = 0; i < form.getLines().size(); i++) {
            BatchDeliveryForm.Line line = form.getLines().get(i);
            if (line == null) {
                continue;
            }
            String path = "lines[" + i + "].";
            boolean newName = line.getNewProductName() != null && !line.getNewProductName().isBlank();
            if (line.getProductId() == null && (!stockIn || !newName)) {
                result.rejectValue(path + "productId", "required", "Select a product or enter a new name for Stock In");
            }
            if (newName && (!stockIn || line.getProductId() != null)) {
                result.rejectValue(path + "newProductName", "invalid", "Invalid new product selection");
            }
            if (stockIn) {
                if (line.getPurchaseCostPerKg() == null && !result.hasFieldErrors(path + "purchaseCostPerKg")) {
                    result.rejectValue(path + "purchaseCostPerKg", "required", "Enter the purchase cost per kg");
                }
            } else {
                if (line.getCategory() == null && !result.hasFieldErrors(path + "category")) {
                    result.rejectValue(path + "category", "required", "Select a loss category");
                }
                if (line.getReason() == null || line.getReason().isBlank()) {
                    result.rejectValue(path + "reason", "required", "Enter a reason or reference");
                }
            }
        }
    }

    @PostMapping("/save")
    public String save(
            @Valid @ModelAttribute("movementForm")
            MovementForm form,
            BindingResult result,
            Model model) {

        if (form.getType() == MovementType.STOCK_OUT) {
            return "redirect:/inventory-loss";
        }
        if (form.getType() == MovementType.STOCK_IN) {
            if (form.getSupplierId() == null) {
                result.rejectValue("supplierId", "required", "Select an active supplier");
            }
            if (form.getDeliveryReceiptNumber() == null
                    || form.getDeliveryReceiptNumber().isBlank()) {
                result.rejectValue("deliveryReceiptNumber", "required", "Enter a delivery receipt number");
            }
        }

        if (form.getType() == MovementType.STOCK_IN &&
                form.getPurchaseCostPerKg() == null) {

            result.rejectValue(
                    "purchaseCostPerKg",
                    "required",
                    "Purchase cost per kg is required for stock-in");
        }

        if (form.getLocationId() != null) {

            StockLocation location = locations
                    .findById(form.getLocationId())
                    .orElse(null);

            if (location == null || !location.isActive()) {

                result.rejectValue(
                        "locationId",
                        "invalid",
                        "Please select a valid active stock location");
            }
        }

        if (result.hasErrors()) {

            loadFormOptions(model);

            return "movement-form";
        }

        try {

            inventory.record(form);

            return "redirect:/inventory";

        } catch (IllegalArgumentException |
                 IllegalStateException ex) {

            model.addAttribute(
                    "error",
                    ex.getMessage());

            loadFormOptions(model);

            return "movement-form";
        }
    }
}
