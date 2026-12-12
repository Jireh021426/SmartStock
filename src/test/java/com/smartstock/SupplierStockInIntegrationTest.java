package com.smartstock;

import com.smartstock.model.*;
import com.smartstock.repository.*;
import com.smartstock.service.InventoryService;
import com.smartstock.service.LegacyInventoryMigration;
import java.math.BigDecimal;
import java.time.LocalDate;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.AutoConfigureMockMvc;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.mock.mockito.MockBean;
import org.springframework.security.core.userdetails.UserDetailsService;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.request.MockHttpServletRequestBuilder;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;
import static org.junit.jupiter.api.Assertions.*;
import static org.hamcrest.Matchers.containsString;
import static org.hamcrest.Matchers.not;
import com.smartstock.service.InventoryHistoryService;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.csrf;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.user;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.*;

@SpringBootTest(properties = {
    "spring.datasource.url=jdbc:h2:mem:smartstock_supplier_test;DB_CLOSE_DELAY=-1",
    "spring.jpa.hibernate.ddl-auto=create-drop",
    "spring.sql.init.mode=never",
    "smartstock.migration.enabled=false"
})
@ActiveProfiles("test")
@AutoConfigureMockMvc
@Transactional
class SupplierStockInIntegrationTest {

    @Autowired private InventoryService inventory;
    @Autowired private SupplierRepository suppliers;
    @Autowired private ProductRepository products;
    @Autowired private StockLocationRepository locations;
    @Autowired private StockMovementRepository movements;
    @Autowired private LocationInventoryRepository balances;
    @Autowired private MockMvc mvc;
    @Autowired private InventoryHistoryService history;

    @Autowired private SupplierPayableRepository payables;
    @Autowired private SupplierSettlementRepository settlements;
    @Autowired private com.smartstock.service.SupplierPayableService payableService;
    @Autowired private StockLotEntryRepository lots;
    @Autowired private com.smartstock.service.InventoryLossService adjustmentService;
    @Autowired private InventoryLossRequestRepository adjustmentRequests;

    @Test
    void creditBatchCreatesOnePayableAndSettlementsDoNotChangeStock() {
        Supplier supplier = suppliers.save(new Supplier(unique(), "Credit supplier", null, null));
        MovementForm movement = sampleMovement(supplier.getId());
        BatchDeliveryForm batch = new BatchDeliveryForm();
        batch.setSupplierId(supplier.getId());
        batch.setDeliveryReceiptNumber("DR-CREDIT");
        batch.setInvoiceReference("INV-CREDIT");
        batch.setCreditPurchase(true);
        batch.setLocationId(movement.getLocationId());
        var line = new BatchDeliveryForm.Line();
        line.setProductId(movement.getProductId());
        line.setWeightKg(new BigDecimal("2.000"));
        line.setPurchaseCostPerKg(new BigDecimal("180.00"));
        batch.getLines().add(line);
        inventory.recordBatchDelivery(batch, "admin");

        var payable = payables.findAllByOrderByDueDateAscIdAsc().stream()
                .filter(p -> p.getSupplier().getId().equals(supplier.getId())).findFirst().orElseThrow();
        assertEquals(new BigDecimal("360.00"), payable.getOutstanding());
        assertEquals(batch.getBusinessDate().plusDays(30), payable.getDueDate());
        payableService.settle(payable.getId(), "PAY-1", batch.getBusinessDate(), new BigDecimal("100.00"), "manager");
        assertEquals(new BigDecimal("260.00"), payable.getOutstanding());
        payableService.settle(payable.getId(), "PAY-2", batch.getBusinessDate(), new BigDecimal("260.00"), "manager");
        assertEquals(0, payable.getOutstanding().signum());
        assertEquals(2, settlements.findAllByOrderByPaymentDateDesc().stream()
                .filter(p -> p.getPayable().getId().equals(payable.getId())).count());
        assertEquals(new BigDecimal("2.000"), products.findById(movement.getProductId()).orElseThrow().getStockKg());
        assertThrows(IllegalStateException.class, () -> payableService.settle(payable.getId(), "pay-1",
                batch.getBusinessDate(), new BigDecimal("10.00"), "manager"));
    }

    @Test
    void independentlyApprovedLossUsesOldestDocumentedLot() {
        Supplier supplier = suppliers.save(new Supplier(unique(), "Inventory supplier", null, null));
        MovementForm movement = sampleMovement(supplier.getId());
        LocalDate today = movement.getBusinessDate();
        movement.setBusinessDate(today.minusDays(2));
        inventory.record(movement);
        movement.setBusinessDate(today.minusDays(1));
        movement.setPurchaseCostPerKg(new BigDecimal("220.00"));
        movement.setDeliveryReceiptNumber("DR-TEST-002");
        inventory.record(movement);

        adjustmentService.submit(UUID.randomUUID(), movement.getProductId(), movement.getLocationId(), null,
                null, InventoryLossRequest.Cause.SPOILAGE, new BigDecimal("2.500"), today, "Temperature excursion", "auditor");
        var request = adjustmentRequests.findAllByOrderByIdDesc().getFirst();
        adjustmentService.review(request.getId(), true, "Checked and weighed", "manager");
        assertEquals(new BigDecimal("470.00"), request.getPostedImpact());
        var remaining = lots.atLocation(movement.getLocationId(), movement.getProductId());
        assertEquals(1, remaining.size());
        assertEquals(new BigDecimal("1.500"), remaining.getFirst().getRemaining());
        assertEquals(new BigDecimal("220.00"), remaining.getFirst().getLot().getUnitCost());
    }

    @Test
    void financeControlsRequireAuthorizedRolesAndRender() throws Exception {
        for (String path : java.util.List.of("/finance", "/supplier-payables", "/stock-lots", "/inventory-loss")) {
            mvc.perform(get(path).with(user("manager").roles("MANAGER"))).andExpect(status().isOk());
            mvc.perform(get(path).with(user("cashier").roles("CASHIER"))).andExpect(status().isForbidden());
        }
    }

    @MockBean private LegacyInventoryMigration legacyInventoryMigration;
    @MockBean(name = "temporaryAdminService")
    private UserDetailsService temporaryAdminService;

    private String unique() {
        return UUID.randomUUID().toString().replace("-", "").substring(0, 12);
    }

    private MovementForm sampleMovement(Long supplierId) {
        String u = unique();
        WholeChicken product = products.save(new WholeChicken(
                "ST_SUP_" + u, "Supplier Test Chicken " + u,
                new BigDecimal("195.00"), new BigDecimal("5.000")));
        StockLocation location = locations.save(new StockLocation(
                "ST_SUP_" + u, "Supplier Test Storage " + u, "STORAGE"));
        MovementForm form = new MovementForm();
        form.setProductId(product.getId());
        form.setLocationId(location.getId());
        form.setType(MovementType.STOCK_IN);
        form.setWeightKg(new BigDecimal("2.000"));
        form.setPurchaseCostPerKg(new BigDecimal("180.00"));
        form.setBusinessDate(LocalDate.now(java.time.ZoneId.of("Asia/Manila")));
        form.setReason("Test supplier delivery");
        form.setSupplierId(supplierId);
        form.setDeliveryReceiptNumber("DR-TEST-001");
        return form;
    }

    @Test
    void stockInPersistsSupplierAndReceiptWithoutChangingAccounting() {
        String code = unique();
        Supplier supplier = suppliers.save(new Supplier(
                "SUP_" + code, "Marcela Test " + code, null, null));
        MovementForm form = sampleMovement(supplier.getId());

        inventory.record(form);

        StockMovement entry = movements.findAllByOrderByRecordedAtDescIdDesc().stream()
                .filter(m -> m.getProduct().getId().equals(form.getProductId()))
                .findFirst().orElseThrow();
        assertEquals(supplier.getId(), entry.getSupplier().getId());
        assertEquals("DR-TEST-001", entry.getDeliveryReceiptNumber());
        assertEquals(supplier.getName(), entry.getSupplierNameAtDelivery());
        assertEquals(supplier.getCode(), entry.getSupplierCodeAtDelivery());
        assertEquals(0, entry.getWeightKg().compareTo(new BigDecimal("2.000")));
        assertEquals(0, entry.getTotalPurchaseCost().compareTo(new BigDecimal("360.00")));
        assertEquals(0, products.findById(form.getProductId()).orElseThrow()
                .getStockKg().compareTo(new BigDecimal("2.000")));
    }

    @Test
    void adminCanSaveBatchAndEachLineUsesExistingStockInAccounting() throws Exception {
        Supplier supplier = suppliers.save(new Supplier(unique(), "Batch Test Supplier", null, null));
        MovementForm first = sampleMovement(supplier.getId());
        MovementForm second = sampleMovement(supplier.getId());
        inventory.record(first);

        mvc.perform(get("/inventory/new").with(user("admin").roles("ADMIN")))
                .andExpect(status().isOk())
                .andExpect(content().string(containsString("name=\"lines[0].productId\"")))
                .andExpect(content().string(not(containsString("Single-product Stock In"))));
        mvc.perform(get("/inventory/new").param("type", "STOCK_OUT").with(user("admin").roles("ADMIN")))
                .andExpect(status().isOk()).andExpect(view().name("batch-delivery-form"))
                .andExpect(content().string(containsString("name=\"lines[0].category\"")))
                .andExpect(content().string(not(containsString("name=\"supplierId\""))))
                .andExpect(content().string(not(containsString("Back to Stock History"))));

        mvc.perform(batchRequest(first, second.getProductId()).with(user("admin").roles("ADMIN")).with(csrf()))
                .andExpect(redirectedUrl("/inventory"));

        Product updated = products.findById(first.getProductId()).orElseThrow();
        assertEquals(new BigDecimal("4.000"), updated.getStockKg());
        assertEquals(new BigDecimal("190.00"), updated.getCostPerKg());
        assertEquals(new BigDecimal("3.000"), balances.findByLocationIdAndProductId(
                first.getLocationId(), second.getProductId()).orElseThrow().getStockKg());
        var saved = movements.findAllByOrderByRecordedAtDescIdDesc().stream()
                .filter(entry -> "BATCH-RECEIPT".equals(entry.getDeliveryReceiptNumber())).toList();
        assertEquals(2, saved.size());
        assertTrue(saved.stream().allMatch(entry -> supplier.getId().equals(entry.getSupplier().getId())));
    }

    @Test
    @Transactional(propagation = Propagation.NOT_SUPPORTED)
    void invalidLaterBatchLineRollsBackEarlierStockAndAuditChanges() throws Exception {
        Supplier supplier = suppliers.save(new Supplier(unique(), "Rollback Batch Supplier", null, null));
        MovementForm first = sampleMovement(supplier.getId());
        long movementCount = movements.count();

        mvc.perform(batchRequest(first, Long.MAX_VALUE).with(user("admin").roles("ADMIN")).with(csrf()))
                .andExpect(status().isOk())
                .andExpect(content().string(containsString("Product not found")));

        assertEquals(new BigDecimal("0.000"), products.findById(first.getProductId()).orElseThrow().getStockKg());
        assertTrue(balances.findByLocationIdAndProductId(first.getLocationId(), first.getProductId()).isEmpty());
        assertEquals(movementCount, movements.count());
    }

    @Test
    void batchRequiresAdminAndCsrfAndDisplaysFieldErrors() throws Exception {
        var admin = user("admin").roles("ADMIN");
        mvc.perform(post("/inventory/batch-delivery").with(admin)).andExpect(status().isForbidden());
        mvc.perform(post("/inventory/batch-delivery").with(user("manager").roles("MANAGER")).with(csrf()))
                .andExpect(status().isForbidden());
        mvc.perform(post("/inventory/batch-delivery").with(admin).with(csrf())
                        .param("lines[0].weightKg", "-1"))
                .andExpect(status().isOk())
                .andExpect(content().string(containsString("Enter a positive weight")))
                .andExpect(content().string(containsString("Enter a delivery receipt or invoice number")));
        mvc.perform(post("/inventory/batch-delivery").with(admin).with(csrf())
                        .param("type", "STOCK_OUT")
                        .param("lines[0].weightKg", "1.000"))
                .andExpect(status().isOk())
                .andExpect(content().string(containsString("Select a loss category")))
                .andExpect(content().string(containsString("Enter a reason or reference")))
                .andExpect(content().string(not(containsString("Enter a delivery receipt or invoice number"))));
    }

    @Test
    void stockOutBatchUsesExistingLossCategoriesCostAndReferences() throws Exception {
        Supplier supplier = suppliers.save(new Supplier(unique(), "Loss Test Supplier", null, null));
        MovementForm first = sampleMovement(supplier.getId());
        MovementForm second = sampleMovement(supplier.getId());
        second.setLocationId(first.getLocationId());
        inventory.record(first);
        inventory.record(second);

        mvc.perform(stockOutRequest(first, second, "0.500").with(user("admin").roles("ADMIN")).with(csrf()))
                .andExpect(redirectedUrl("/inventory"));
        assertEquals(new BigDecimal("1.000"), products.findById(first.getProductId()).orElseThrow().getStockKg());
        assertEquals(new BigDecimal("1.500"), balances.findByLocationIdAndProductId(
                first.getLocationId(), second.getProductId()).orElseThrow().getStockKg());
        var losses = movements.findAllByOrderByRecordedAtDescIdDesc().stream()
                .filter(entry -> entry.getType() == MovementType.STOCK_OUT).toList();
        assertTrue(losses.stream().anyMatch(entry -> "Loss line 1".equals(entry.getReason())
                && entry.getCategory() == MovementCategory.SPOILAGE
                && new BigDecimal("180.00").equals(entry.getInventoryLossValue())));
        assertTrue(losses.stream().anyMatch(entry -> "Loss line 2".equals(entry.getReason())
                && entry.getCategory() == MovementCategory.DAMAGE
                && new BigDecimal("90.00").equals(entry.getInventoryLossValue())));

        var filter = new InventoryHistoryService.Filters(first.getBusinessDate(), first.getBusinessDate(),
                MovementType.STOCK_OUT, null, first.getLocationId(), null, null);
        var grouped = history.search(filter, true, true, 0, 10);
        assertEquals(1, grouped.records());
        assertEquals(2, grouped.transactions().getFirst().lines().size());
        assertEquals(new BigDecimal("270.00"), grouped.transactions().getFirst().lossValue());
        assertEquals(2, history.search(filter, false, true, 0, 10).records());
    }

    @Test
    void purchaseSuggestionPrefersSupplierAsOfBusinessDateAndUsesActualPurchaseCost() throws Exception {
        Supplier preferred = suppliers.save(new Supplier(unique(), "Preferred Supplier", null, null));
        Supplier other = suppliers.save(new Supplier(unique(), "Other Supplier", null, null));
        MovementForm form = sampleMovement(preferred.getId());
        LocalDate today = form.getBusinessDate();
        form.setBusinessDate(today.minusDays(3));
        form.setPurchaseCostPerKg(new BigDecimal("150.00"));
        inventory.record(form);
        form.setSupplierId(other.getId());
        form.setBusinessDate(today.minusDays(2));
        form.setPurchaseCostPerKg(new BigDecimal("170.00"));
        inventory.record(form);
        form.setSupplierId(preferred.getId());
        form.setBusinessDate(today);
        form.setPurchaseCostPerKg(new BigDecimal("190.00"));
        inventory.record(form);

        var prior = inventory.suggestPurchaseCost(form.getProductId(), preferred.getId(), today.minusDays(1));
        assertEquals("150.00", prior.costPerKg());
        assertEquals(today.minusDays(3), prior.businessDate());
        assertFalse(prior.fallback());
        assertEquals("190.00", inventory.suggestPurchaseCost(form.getProductId(), preferred.getId(), today).costPerKg());
        var fallback = inventory.suggestPurchaseCost(form.getProductId(), Long.MAX_VALUE, today.minusDays(1));
        assertEquals("170.00", fallback.costPerKg());
        assertEquals(other.getName(), fallback.supplier());
        assertTrue(fallback.fallback());
        assertNull(inventory.suggestPurchaseCost(form.getProductId(), preferred.getId(), today.minusDays(4)));

        var lookup = get("/inventory/purchase-suggestion")
                .param("productId", form.getProductId().toString())
                .param("supplierId", preferred.getId().toString())
                .param("businessDate", today.minusDays(1).toString());
        mvc.perform(lookup.with(user("admin").roles("ADMIN")))
                .andExpect(status().isOk()).andExpect(jsonPath("$.costPerKg").value("150.00"));
        mvc.perform(get("/inventory/location-stock").param("locationId", form.getLocationId().toString())
                        .with(user("manager").roles("MANAGER")))
                .andExpect(status().isForbidden());
    }

    @Test
    void historyUsesPersistedBatchIdsKeepsLegacyStandaloneAndRejectsRepeatSubmission() throws Exception {
        Supplier supplier = suppliers.save(new Supplier(unique(), "Grouped Supplier", null, null));
        MovementForm first = sampleMovement(supplier.getId());
        MovementForm second = sampleMovement(supplier.getId());
        first.setDeliveryReceiptNumber("BATCH-RECEIPT");
        inventory.record(first);
        long initialCount = movements.count();
        String requestId = UUID.randomUUID().toString();

        mvc.perform(batchRequest(first, second.getProductId()).param("requestId", requestId)
                        .with(user("recorder").roles("ADMIN")).with(csrf()))
                .andExpect(redirectedUrl("/inventory"));
        mvc.perform(batchRequest(first, second.getProductId()).param("requestId", requestId)
                        .with(user("recorder").roles("ADMIN")).with(csrf()))
                .andExpect(content().string(containsString("already recorded")));
        assertEquals(initialCount + 2, movements.count());
        mvc.perform(batchRequest(first, second.getProductId()).param("requestId", UUID.randomUUID().toString())
                        .with(user("recorder").roles("ADMIN")).with(csrf()))
                .andExpect(redirectedUrl("/inventory"));

        var filter = new InventoryHistoryService.Filters(first.getBusinessDate(), first.getBusinessDate(),
                MovementType.STOCK_IN, supplier.getId(), first.getLocationId(), null, "batch-receipt");
        var historyPage = history.search(filter, true, true, 0, 10);
        assertEquals(3, historyPage.records());
        assertEquals(3, historyPage.summary().supplierDeliveries());
        assertEquals(5, historyPage.summary().movements());
        assertEquals(0, new BigDecimal("12.000").compareTo(historyPage.summary().receivedKg()));
        assertEquals(2, historyPage.transactions().getFirst().productCount());
        assertEquals(new BigDecimal("880.00"), historyPage.transactions().getFirst().purchaseCost());
        assertEquals("recorder", historyPage.transactions().getFirst().header().recordedBy());
        assertNull(historyPage.transactions().getLast().header().recordedBy());

        Product searched = products.findById(second.getProductId()).orElseThrow();
        for (String term : new String[]{searched.getSku(), searched.getName()}) {
            mvc.perform(get("/inventory").param("product", term).with(user("admin").roles("ADMIN")))
                    .andExpect(status().isOk()).andExpect(content().string(containsString(searched.getName())))
                    .andExpect(content().string(containsString("<summary class=\"history-grid\">")))
                    .andExpect(content().string(containsString("class=\"ss-chevron\"")));
            var search = new InventoryHistoryService.Filters(null, null, null, supplier.getId(), null, term, null);
            var matching = history.search(search, true, true, 0, 10);
            assertEquals(2, matching.records());
            assertTrue(matching.transactions().stream().allMatch(batch -> batch.lines().size() == 2));
        }
        assertEquals(new BigDecimal("6.000"), products.findById(first.getProductId()).orElseThrow().getStockKg());
        assertEquals(new BigDecimal("6.000"), products.findById(second.getProductId()).orElseThrow().getStockKg());
    }

    @Test
    @Transactional(propagation = Propagation.NOT_SUPPORTED)
    void stockOutBatchRollsBackWhenLaterLineExceedsLocationStock() throws Exception {
        Supplier supplier = suppliers.save(new Supplier(unique(), "Loss Rollback Supplier", null, null));
        MovementForm first = sampleMovement(supplier.getId());
        MovementForm second = sampleMovement(supplier.getId());
        second.setLocationId(first.getLocationId());
        inventory.record(first);
        inventory.record(second);
        long movementCount = movements.count();

        mvc.perform(stockOutRequest(first, second, "3.000").with(user("admin").roles("ADMIN")).with(csrf()))
                .andExpect(status().isOk())
                .andExpect(content().string(containsString("Insufficient stock")));
        assertEquals(new BigDecimal("2.000"), products.findById(first.getProductId()).orElseThrow().getStockKg());
        assertEquals(new BigDecimal("2.000"), balances.findByLocationIdAndProductId(
                first.getLocationId(), first.getProductId()).orElseThrow().getStockKg());
        assertEquals(movementCount, movements.count());
    }

    private MockHttpServletRequestBuilder stockOutRequest(MovementForm first, MovementForm second, String secondWeight) {
        return post("/inventory/batch-delivery")
                .param("type", "STOCK_OUT")
                .param("locationId", first.getLocationId().toString())
                .param("businessDate", first.getBusinessDate().toString())
                .param("lines[0].productId", first.getProductId().toString())
                .param("lines[0].weightKg", "1.000")
                .param("lines[0].category", "SPOILAGE")
                .param("lines[0].reason", "Loss line 1")
                .param("lines[1].productId", second.getProductId().toString())
                .param("lines[1].weightKg", secondWeight)
                .param("lines[1].category", "DAMAGE")
                .param("lines[1].reason", "Loss line 2");
    }

    private MockHttpServletRequestBuilder batchRequest(MovementForm first, Long secondProduct) {
        return post("/inventory/batch-delivery")
                .param("supplierId", first.getSupplierId().toString())
                .param("locationId", first.getLocationId().toString())
                .param("businessDate", first.getBusinessDate().toString())
                .param("deliveryReceiptNumber", "BATCH-RECEIPT")
                .param("lines[0].productId", first.getProductId().toString())
                .param("lines[0].weightKg", "2.000")
                .param("lines[0].purchaseCostPerKg", "200.00")
                .param("lines[1].productId", secondProduct.toString())
                .param("lines[1].weightKg", "3.000")
                .param("lines[1].purchaseCostPerKg", "160.00");
    }

    @Test
    void stockInRejectsMissingSupplierWithoutChangingInventory() {
        MovementForm form = sampleMovement(null);
        assertThrows(IllegalArgumentException.class, () -> inventory.record(form));
        assertEquals(0, products.findById(form.getProductId()).orElseThrow()
                .getStockKg().compareTo(new BigDecimal("0.000")));
    }

    @Test
    void stockInRejectsInactiveSupplierAndMissingReceipt() {
        String code = unique();
        Supplier supplier = suppliers.save(new Supplier(
                "SUP_" + code, "Inactive Test " + code, null, null));
        MovementForm form = sampleMovement(supplier.getId());
        form.setDeliveryReceiptNumber(" ");
        assertThrows(IllegalArgumentException.class, () -> inventory.record(form));
        supplier.deactivate();
        suppliers.save(supplier);
        form.setDeliveryReceiptNumber("DR-TEST-001");
        assertThrows(IllegalArgumentException.class, () -> inventory.record(form));
    }

    @Test
    void legacyStockMovementRetainsNullableSupplierFields() {
        String u = unique();
        WholeChicken product = products.save(new WholeChicken(
                "ST_OLD_" + u, "Legacy Test " + u,
                new BigDecimal("190.00"), new BigDecimal("5.000")));
        StockMovement legacy = movements.save(new StockMovement(
                product, MovementType.STOCK_IN, new BigDecimal("1.000"), "Legacy movement"));
        assertNull(legacy.getSupplier());
        assertNull(legacy.getDeliveryReceiptNumber());
    }
}
