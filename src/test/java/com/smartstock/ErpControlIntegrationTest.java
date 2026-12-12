package com.smartstock;

import com.smartstock.model.*;
import com.smartstock.repository.*;
import com.smartstock.service.*;
import java.math.BigDecimal;
import java.time.LocalDate;
import java.util.List;
import java.util.UUID;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.AutoConfigureMockMvc;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.mock.mockito.MockBean;
import org.springframework.security.core.userdetails.UserDetailsService;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.web.servlet.MockMvc;
import static org.hamcrest.Matchers.containsString;
import static org.junit.jupiter.api.Assertions.*;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.user;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.*;

@SpringBootTest(properties = {
    "spring.datasource.url=jdbc:h2:mem:smartstock_erp_controls;DB_CLOSE_DELAY=-1",
    "spring.jpa.hibernate.ddl-auto=create-drop",
    "spring.sql.init.mode=never",
    "smartstock.migration.enabled=false"
})
@ActiveProfiles("test")
@AutoConfigureMockMvc
class ErpControlIntegrationTest {
    @Autowired EmployeeRepository employees;
    @Autowired StockLocationRepository locations;
    @Autowired ProductRepository products;
    @Autowired RemittanceRepository remittances;
    @Autowired RemittanceAllocationRepository allocations;
    @Autowired TreasuryService treasury;
    @Autowired InventoryService inventory;
    @Autowired SupplierRepository suppliers;
    @Autowired StockTransferService transfers;
    @Autowired StockLotEntryRepository lotEntries;
    @Autowired SalesService salesService;
    @Autowired PhysicalStockAuditService auditService;
    @Autowired PhysicalStockAuditRepository audits;
    @Autowired MockMvc mvc;
    @MockBean private LegacyInventoryMigration legacyInventoryMigration;
    @MockBean(name = "temporaryAdminService") private UserDetailsService temporaryAdminService;

    @Autowired SupplierPayableRepository payables;
    @Autowired SupplierPayableService payableService;

    @Test
    void onlyExplicitlyAuthorizedAuditorsCanReviewRemittances() throws Exception {
        var auditor = employee(EmployeeRole.AUDITOR, null);
        var principal = user(auditor.getUsername()).roles("AUDITOR");
        mvc.perform(get("/remittances").with(principal)).andExpect(status().isForbidden());
        var stall = location();
        var cashier = employee(EmployeeRole.CASHIER, stall);
        remittances.saveAndFlush(new Remittance(cashier, stall, LocalDate.now(LocationBalanceHistory.MANILA),
                BigDecimal.ZERO, BigDecimal.ZERO, BigDecimal.ZERO, BigDecimal.ZERO));
        mvc.perform(get("/notifications").with(principal)).andExpect(status().isOk())
                .andExpect(content().string(org.hamcrest.Matchers.not(containsString("Remittance awaits verification."))));
        var grant = org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post("/employees/remittance-review")
                .with(user("admin").roles("ADMIN"))
                .with(org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.csrf())
                .param("employeeId", auditor.getId().toString()).param("allowed", "true");
        mvc.perform(grant).andExpect(status().is3xxRedirection());
        assertTrue(employees.findById(auditor.getId()).orElseThrow().isRemittanceReviewer());
        mvc.perform(get("/remittances").with(principal)).andExpect(status().isOk());
        mvc.perform(get("/notifications").with(principal)).andExpect(status().isOk())
                .andExpect(content().string(containsString("Remittance awaits verification.")));
    }

    @Test
    void releasedReserveOnlyReturnsUnspentFunds() {
        var stall = location();
        var cashier = employee(EmployeeRole.CASHIER, stall);
        var manager = employee(EmployeeRole.MANAGER, null);
        LocalDate today = LocalDate.now(LocationBalanceHistory.MANILA);
        var cash = new BigDecimal("100.00");
        var remittance = new Remittance(cashier, stall, today, cash, BigDecimal.ZERO, cash, BigDecimal.ZERO);
        remittance.review(manager, cash, BigDecimal.ZERO, "Verified");
        Long id = remittances.saveAndFlush(remittance).getId();
        treasury.allocate(id, RemittanceAllocation.Kind.SUPPLIER_RESERVE, RemittanceAllocation.Source.CASH,
                new BigDecimal("80.00"), today, key(), "Approved reserve", manager.getUsername());
        var reserve = allocations.findByRemittanceIdAndSource(id, RemittanceAllocation.Source.CASH).getFirst();
        var supplier = suppliers.saveAndFlush(new Supplier(key(), "Reserve Supplier", null, null));
        String invoice = key();
        payableService.reconcile(supplier.getId(), key(), invoice, today, today,
                new BigDecimal("50.00"), "Opening invoice", manager.getUsername());
        var payable = payables.findAllByOrderByDueDateAscIdAsc().stream()
                .filter(p -> invoice.equals(p.getInvoice())).findFirst().orElseThrow();
        payableService.settle(payable.getId(), key(), today, new BigDecimal("50.00"),
                manager.getUsername(), reserve.getId());
        treasury.release(reserve.getId(), "Released remainder", manager.getUsername());
        assertEquals(new BigDecimal("50.00"), allocations.findById(reserve.getId()).orElseThrow().getCommittedAmount());
        assertEquals(0, payables.findById(payable.getId()).orElseThrow().getOutstanding().signum());
        assertThrows(IllegalStateException.class, () -> treasury.allocate(id,
                RemittanceAllocation.Kind.BANK_DEPOSIT, RemittanceAllocation.Source.CASH,
                new BigDecimal("50.01"), today, key(), "Overdraw attempt", manager.getUsername()));
        treasury.allocate(id, RemittanceAllocation.Kind.BANK_DEPOSIT, RemittanceAllocation.Source.CASH,
                new BigDecimal("50.00"), today, key(), "Bank deposit", manager.getUsername());
    }

    @Test
    void concurrentDepositsShareOneVerifiedCashBalance() throws Exception {
        var stall = location();
        var cashier = employee(EmployeeRole.CASHIER, stall);
        var manager = employee(EmployeeRole.MANAGER, null);
        var verified = new Remittance(cashier, stall, LocalDate.now(LocationBalanceHistory.MANILA),
                new BigDecimal("100.00"), BigDecimal.ZERO, new BigDecimal("100.00"), BigDecimal.ZERO);
        verified.review(manager, new BigDecimal("100.00"), BigDecimal.ZERO, "Verified");
        Long id = remittances.saveAndFlush(verified).getId();
        var gate = new CountDownLatch(1);
        try (var workers = Executors.newFixedThreadPool(2)) {
            var first = workers.submit(() -> deposit(id, "BANK-" + UUID.randomUUID(), gate));
            var second = workers.submit(() -> deposit(id, "BANK-" + UUID.randomUUID(), gate));
            gate.countDown();
            assertNotEquals(first.get(15, TimeUnit.SECONDS), second.get(15, TimeUnit.SECONDS));
        }
        assertEquals(1, allocations.findByRemittanceIdAndSourceAndReleasedAtIsNull(
                id, RemittanceAllocation.Source.CASH).size());
    }

    @Test
    void fifoCostSurvivesTransferAndReturn() {
        var main = location();
        var stall = location();
        var product = product();
        var sender = employee(EmployeeRole.SENDER, main);
        var receiver = employee(EmployeeRole.RECEIVER, stall);
        var returnSender = employee(EmployeeRole.SENDER, stall);
        var returnReceiver = employee(EmployeeRole.RECEIVER, main);
        var supplier = suppliers.saveAndFlush(new Supplier(key(), "FIFO Supplier", null, null));
        deliver(main, product, supplier, "190.00", 4);
        deliver(main, product, supplier, "220.00", 2);
        Long transfer = transfers.dispatch(sender.getUsername(), product.getId(), stall.getId(),
                new BigDecimal("3.000"), "Outbound");
        transfers.receive(receiver.getUsername(), transfer, new BigDecimal("3.000"), "Confirmed");
        Long returned = transfers.dispatch(returnSender.getUsername(), product.getId(), main.getId(),
                new BigDecimal("1.000"), "Unsold return");
        transfers.receive(returnReceiver.getUsername(), returned, new BigDecimal("1.000"), "Confirmed");
        var owned = lotEntries.atLocation(main.getId(), product.getId());
        assertEquals(List.of(new BigDecimal("190.00"), new BigDecimal("220.00")),
                owned.stream().map(p -> p.getLot().getUnitCost()).toList());
        assertEquals(List.of(new BigDecimal("1.000"), new BigDecimal("1.000")),
                owned.stream().map(StockLotEntryRepository.Position::getRemaining).toList());
        var atStall = lotEntries.atLocation(stall.getId(), product.getId());
        assertEquals(List.of(new BigDecimal("190.00"), new BigDecimal("220.00")),
                atStall.stream().map(p -> p.getLot().getUnitCost()).toList());
        assertEquals(List.of(new BigDecimal("1.000"), new BigDecimal("1.000")),
                atStall.stream().map(StockLotEntryRepository.Position::getRemaining).toList());
        assertEquals(new BigDecimal("4.000"), products.findById(product.getId()).orElseThrow().getStockKg());
        var cashier = employee(EmployeeRole.CASHIER, main);
        var form = new SaleForm();
        form.setLocationId(main.getId());
        form.setProductId(product.getId());
        form.setWeightKg(new BigDecimal("1.500"));
        Sale sale = salesService.recordSale(cashier.getUsername(), form);
        assertEquals(new BigDecimal("300.00"), sale.getCostAtSale());
        assertEquals(new BigDecimal("0.000"), sale.getLegacyCostWeightKg());
        assertEquals(sale.getId(), salesService.recordSale(cashier.getUsername(), form).getId());
        form.setWeightKg(new BigDecimal("0.250"));
        assertThrows(IllegalArgumentException.class, () -> salesService.recordSale(cashier.getUsername(), form));

    }

    @Test
    void physicalBatchCannotPartiallyApproveStaleStock() throws Exception {
        var stall = location();
        var first = product();
        var second = product();
        var supplier = suppliers.saveAndFlush(new Supplier(key(), "Audit Supplier", null, null));
        var auditor = employee(EmployeeRole.AUDITOR, null);
        var manager = employee(EmployeeRole.MANAGER, null);
        deliver(stall, first, supplier, "180.00", 4);
        deliver(stall, second, supplier, "200.00", 2);
        UUID batch = UUID.randomUUID();
        assertEquals(2, auditService.countBatch(auditor.getUsername(), stall.getId(),
                List.of(first.getId(), second.getId()), List.of(new BigDecimal("1.000"), new BigDecimal("1.000")),
                "Blind count", batch));
        assertThrows(IllegalStateException.class, () -> auditService.countBatch(auditor.getUsername(), stall.getId(),
                List.of(first.getId(), second.getId()), List.of(new BigDecimal("1.000"), new BigDecimal("1.000")),
                "Retried request", batch));
        deliver(stall, second, supplier, "205.00", 1);
        assertThrows(IllegalStateException.class,
                () -> auditService.reviewBatch(manager.getUsername(), batch.toString(), true, "Review all"));
        assertTrue(audits.findAllByBatchReferenceOrderByProductIdAsc(batch.toString()).stream()
                .allMatch(a -> a.getStatus() == PhysicalStockAudit.Status.PENDING));
        mvc.perform(get("/audits").with(user(manager.getUsername()).roles("MANAGER")))
                .andExpect(status().isOk()).andExpect(content().string(containsString("Batch review")));
        mvc.perform(get("/notifications").with(user(manager.getUsername()).roles("MANAGER")))
                .andExpect(status().isOk()).andExpect(content().string(containsString("Physical count awaits review.")));
        assertEquals(2, auditService.reviewBatch(manager.getUsername(), batch.toString(), false, "Recount required"));
    }

    private boolean deposit(Long id, String reference, CountDownLatch gate) throws InterruptedException {
        gate.await();
        try {
            treasury.allocate(id, RemittanceAllocation.Kind.BANK_DEPOSIT, RemittanceAllocation.Source.CASH,
                    new BigDecimal("75.00"), LocalDate.now(LocationBalanceHistory.MANILA),
                    reference, "Bank deposit", "manager");
            return true;
        } catch (IllegalStateException insufficient) {
            assertTrue(insufficient.getMessage().contains("exceeds"));
            return false;
        }
    }

    private void deliver(StockLocation at, Product product, Supplier supplier, String cost, int age) {
        var form = new MovementForm();
        form.setLocationId(at.getId());
        form.setProductId(product.getId());
        form.setSupplierId(supplier.getId());
        form.setBusinessDate(LocalDate.now(LocationBalanceHistory.MANILA).minusDays(age));
        form.setDeliveryReceiptNumber(key());
        form.setReason("Inventory delivery fixture");
        form.setWeightKg(new BigDecimal("2.000"));
        form.setPurchaseCostPerKg(new BigDecimal(cost));
        inventory.record(form);
    }

    private StockLocation location() {
        return locations.saveAndFlush(new StockLocation(key(), "ERP stall", "STALL"));
    }

    private Employee employee(EmployeeRole role, StockLocation location) {
        return employees.saveAndFlush(new Employee("ERP tester", key().toLowerCase(java.util.Locale.ROOT), "fixture-hash", role, location));
    }

    private Product product() {
        return products.saveAndFlush(new WholeChicken(key(), "ERP product",
                new BigDecimal("250.00"), new BigDecimal("3.000")));
    }

    private static String key() { return "E" + UUID.randomUUID().toString().substring(0, 10); }
}
