package com.smartstock;

import com.smartstock.model.*;
import com.smartstock.repository.*;
import com.smartstock.service.IndependentStallService;
import com.smartstock.service.LegacyInventoryMigration;
import com.smartstock.service.ReportService;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.AutoConfigureMockMvc;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.mock.mockito.MockBean;
import org.springframework.security.core.userdetails.UserDetailsService;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.mock.web.MockHttpSession;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.web.servlet.MockMvc;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.time.YearMonth;
import java.time.ZoneId;
import java.util.UUID;

import static org.junit.jupiter.api.Assertions.*;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.user;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.csrf;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.*;
import static org.hamcrest.Matchers.containsString;

@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.MOCK, properties = {
        "spring.datasource.url=jdbc:h2:mem:smartstock_test;DB_CLOSE_DELAY=-1",
        "spring.jpa.hibernate.ddl-auto=create-drop"})
@ActiveProfiles("test")
@AutoConfigureMockMvc
class IndependentStallFlowTest {
    @Autowired IndependentStallService service;
    @Autowired ProductRepository products;
    @Autowired StockLocationRepository locations;
    @Autowired LocationInventoryRepository inventories;
    @Autowired CustomerRepository customers;
    @Autowired CreditPaymentRepository payments;
    @Autowired SaleRepository sales;
    @Autowired EmployeeRepository employees;
    @Autowired ReportService reports;
    @Autowired MockMvc mvc;
    @Autowired PasswordEncoder passwordEncoder;

    @MockBean LegacyInventoryMigration legacyInventoryMigration;
    @MockBean(name = "temporaryAdminService") UserDetailsService temporaryAdminService;

    Long customerId;
    Long productId;
    Long locationId;
    LocalDate businessDate;

    @Test
    void ownershipViewsSeparateAccounts() throws Exception {
        String key = UUID.randomUUID().toString();
        for (String group : java.util.List.of("own", "other")) {
            mvc.perform(post("/independent-stalls/save").with(user("admin").roles("ADMIN")).with(csrf())
                    .param("name", group + key).param("phone", group + "-" + key)
                    .param("ownership", group).param("origin", group))
                    .andExpect(redirectedUrl("/" + group + "-stalls"));
        }
        for (String group : java.util.List.of("own", "other")) {
            String route = "/" + group + "-stalls";
            mvc.perform(get(route).with(user("admin").roles("ADMIN")))
                    .andExpect(status().isOk()).andExpect(content().string(containsString(group + key)))
                    .andExpect(content().string(org.hamcrest.Matchers.not(containsString(
                            (group.equals("own") ? "other" : "own") + key))));
            mvc.perform(get(route).with(user("cashier").roles("CASHIER"))).andExpect(status().isForbidden());
        }
    }
    @BeforeEach
    void setup() {
        String key = UUID.randomUUID().toString().substring(0, 12);
        WholeChicken product = new WholeChicken("WC_" + key, "Test chicken", new BigDecimal("190"), new BigDecimal("5"));
        product.setCostPerKg(new BigDecimal("160.00"));
        product.changeStock(new BigDecimal("200.000"));
        product = products.save(product);
        StockLocation location = locations.save(new StockLocation("ST_" + key, "Cold storage", "STORAGE"));
        LocationInventory balance = new LocationInventory(location, product);
        balance.changeStock(new BigDecimal("200.000"));
        inventories.save(balance);
        Customer customer = customers.save(new Customer("Independent Stall " + key, "PH_" + key, CustomerType.INDEPENDENT_STALL));
        customerId = customer.getId();
        productId = product.getId();
        locationId = location.getId();
        businessDate = LocalDate.now(ZoneId.of("Asia/Manila")).minusDays(4);
    }

    private IndependentDeliveryForm delivery(String weight) {
        IndependentDeliveryForm form = new IndependentDeliveryForm();
        form.setCustomerId(customerId);
        form.setProductId(productId);
        form.setLocationId(locationId);
        form.setWeightKg(new BigDecimal(weight));
        form.setPricePerKg(new BigDecimal("180.00"));
        form.setBusinessDate(businessDate);
        return form;
    }

    @Test
    void assignedStallReceiverConfirmsDispatchAndPostsCreditOnce() throws Exception {
        String key = UUID.randomUUID().toString().substring(0, 12);
        StockLocation source = locations.findById(locationId).orElseThrow();
        Customer stall = customers.findById(customerId).orElseThrow();
        Employee sender = employees.save(new Employee("Dispatch operator", "send_" + key, "hash",
                EmployeeRole.SENDER, source));
        String password = "StallReceiverTestPassword";
        Employee receiver = new Employee("Stall receiver", "receive_" + key, passwordEncoder.encode(password),
                EmployeeRole.RECEIVER, null);
        receiver.assignIndependentStall(stall);
        employees.save(receiver);
        Customer otherStall = customers.save(new Customer("Other stall " + key,
                "OTHER_" + key, CustomerType.INDEPENDENT_STALL));
        Employee otherReceiver = new Employee("Other receiver", "other_" + key, "hash",
                EmployeeRole.RECEIVER, null);
        otherReceiver.assignIndependentStall(otherStall);
        employees.save(otherReceiver);

        String requestId = UUID.randomUUID().toString();
        LocalDate receiptDate = LocalDate.now(ZoneId.of("Asia/Manila"));
        BigDecimal revenueBeforeDispatch = monthlyRevenue(receiptDate);
        mvc.perform(post("/transfers/dispatch").with(csrf()).with(user(sender.getUsername()).roles("SENDER"))
                .param("productId", productId.toString()).param("destinationId", "-" + customerId)
                .param("weightKg", "10").param("creditPrice", "180").param("creditRequestId", requestId))
                .andExpect(status().is3xxRedirection()).andExpect(flash().attributeExists("notice"));

        var dispatch = service.dispatchHistory().stream()
                .filter(d -> d.getCustomer().getId().equals(customerId)).findFirst().orElseThrow();
        String id = dispatch.getId().toString();
        assertFalse(sales.existsByDeliveryRequestId(requestId));
        assertEquals(revenueBeforeDispatch, monthlyRevenue(receiptDate));
        assertEquals(0, customers.findById(customerId).orElseThrow().getBalance().signum());
        assertEquals(0, products.findById(productId).orElseThrow().getStockKg().compareTo(new BigDecimal("190")));
        var login = mvc.perform(post("/login").with(csrf())
                        .param("username", receiver.getUsername()).param("password", password))
                .andExpect(redirectedUrl("/transfers")).andReturn();
        var receiverSession = (MockHttpSession) login.getRequest().getSession(false);
        assertNotNull(receiverSession);
        mvc.perform(get("/transfers").session(receiverSession))
                .andExpect(status().isOk())
                .andExpect(content().string(containsString("Confirm Receipt")))
                .andExpect(content().string(containsString("Dispatch operator</strong> delivered the product")));
        mvc.perform(get("/transfers").with(user(otherReceiver.getUsername()).roles("RECEIVER")))
                .andExpect(status().isOk()).andExpect(content().string(containsString("No deliveries are awaiting")));
        mvc.perform(post("/transfers/receive-credit").with(csrf())
                .with(user(sender.getUsername()).roles("SENDER"))
                .param("dispatchId", id).param("confirmed", "true"))
                .andExpect(status().isForbidden());
        mvc.perform(post("/transfers/receive-credit").with(csrf())
                .with(user(otherReceiver.getUsername()).roles("RECEIVER"))
                .param("dispatchId", id).param("confirmed", "true"))
                .andExpect(status().is3xxRedirection()).andExpect(flash().attributeExists("error"));
        mvc.perform(post("/transfers/receive-credit").with(csrf())
                .with(user(receiver.getUsername()).roles("RECEIVER")).param("dispatchId", id))
                .andExpect(status().is3xxRedirection()).andExpect(flash().attributeExists("error"));
        assertFalse(sales.existsByDeliveryRequestId(requestId));

        var confirmation = post("/transfers/receive-credit").with(csrf())
                .session(receiverSession)
                .param("dispatchId", id).param("confirmed", "true");
        mvc.perform(confirmation).andExpect(status().is3xxRedirection())
                .andExpect(flash().attributeExists("notice"));
        mvc.perform(confirmation).andExpect(status().is3xxRedirection())
                .andExpect(flash().attributeExists("error"));

        assertTrue(sales.existsByDeliveryRequestId(requestId));
        assertEquals(revenueBeforeDispatch.add(new BigDecimal("1800.00")), monthlyRevenue(receiptDate));
        assertEquals(0, customers.findById(customerId).orElseThrow().getBalance().compareTo(new BigDecimal("1800")));
        assertEquals(0, inventories.findByLocationIdAndProductId(locationId, productId)
                .orElseThrow().getStockKg().compareTo(new BigDecimal("190")));
        mvc.perform(get("/transfers").with(user(sender.getUsername()).roles("SENDER")))
                .andExpect(status().isOk()).andExpect(content().string(containsString("Stall receiver")))
                .andExpect(content().string(containsString("RECEIVED")));
    }

    @Test
    void fullDeliveryBecomesDebtAndDeductsCompanyStockOnce() {
        BigDecimal previousRevenue = (BigDecimal) reports.daily(businessDate).get("revenue");
        Sale sale = service.recordDelivery(delivery("100.000"));
        assertEquals(0, sale.getTotal().compareTo(new BigDecimal("18000.00")));
        assertEquals(businessDate, sale.getBusinessDate());
        assertNotNull(sale.getDeliveryReference());
        assertEquals(0, customers.findById(customerId).orElseThrow().getBalance().compareTo(new BigDecimal("18000.00")));
        assertEquals(0, products.findById(productId).orElseThrow().getStockKg().compareTo(new BigDecimal("100.000")));
        assertEquals(0, inventories.findByLocationIdAndProductId(locationId, productId).orElseThrow().getStockKg().compareTo(new BigDecimal("100.000")));
        assertNull(sale.getCashier());
        assertEquals(0, ((BigDecimal) reports.daily(businessDate).get("revenue"))
                .subtract(previousRevenue).compareTo(new BigDecimal("18000.00")));
    }

    @Test
    void partialPaymentReducesDebtAndCountsOnBusinessDateNotRecordedDay() {
        BigDecimal previousCollections = (BigDecimal) reports.daily(businessDate).get("collected");
        service.recordDelivery(delivery("100.000"));
        BigDecimal revenueBeforePayment = monthlyRevenue(businessDate);
        IndependentPaymentForm payment = new IndependentPaymentForm();
        payment.setCustomerId(customerId);
        payment.setAmount(new BigDecimal("12000.00"));
        payment.setMethod(PaymentMethod.CASH);
        payment.setBusinessDate(businessDate);
        service.recordPayment(payment);
        assertEquals(revenueBeforePayment, monthlyRevenue(businessDate));
        assertEquals(0, customers.findById(customerId).orElseThrow().getBalance().compareTo(new BigDecimal("6000.00")));
        CreditPayment saved = payments.findByRequestId(payment.getRequestId()).orElseThrow();
        assertNull(saved.getCashier());
        assertEquals(businessDate, saved.getBusinessDate());
        assertEquals(0, ((BigDecimal) reports.daily(businessDate).get("collected"))
                .subtract(previousCollections).compareTo(new BigDecimal("12000.00")));
        assertThrows(IllegalArgumentException.class, () -> service.recordPayment(payment));
        assertEquals(0, customers.findById(customerId).orElseThrow().getBalance().compareTo(new BigDecimal("6000.00")));
    }

    private BigDecimal monthlyRevenue(LocalDate date) {
        var month = YearMonth.from(date);
        var trend = (ReportService.RevenueTrend) reports.monthly(date, month, month).get("revenueTrend");
        return trend.total();
    }

    @Test
    void deliveryReferenceIsAutomaticAndUniqueForSameStallAndDay() {
        Sale first = service.recordDelivery(delivery("60.000"));
        Sale second = service.recordDelivery(delivery("40.000"));
        String expectedPrefix = "DR-" + businessDate.format(
                java.time.format.DateTimeFormatter.BASIC_ISO_DATE)
                + "-IS" + String.format(java.util.Locale.ROOT, "%03d", customerId) + "-";
        assertTrue(first.getDeliveryReference().startsWith(expectedPrefix));
        assertTrue(second.getDeliveryReference().startsWith(expectedPrefix));
        assertNotEquals(first.getDeliveryReference(), second.getDeliveryReference());
        assertTrue(sales.existsByDeliveryReference(first.getDeliveryReference()));
        assertTrue(sales.existsByDeliveryReference(second.getDeliveryReference()));
        assertEquals(0, products.findById(productId).orElseThrow().getStockKg()
                .compareTo(new BigDecimal("100.000")));
    }

    @Test
    void repeatedSubmissionCannotChargeTheCustomerOrDeductStockTwice() {
        IndependentDeliveryForm form = delivery("100.000");
        Sale saved = service.recordDelivery(form);
        assertNotNull(saved.getDeliveryReference());
        assertEquals(form.getRequestId(), saved.getDeliveryRequestId());
        assertThrows(IllegalArgumentException.class, () -> service.recordDelivery(form));
        assertEquals(0, products.findById(productId).orElseThrow().getStockKg()
                .compareTo(new BigDecimal("100.000")));
        assertEquals(0, customers.findById(customerId).orElseThrow().getBalance()
                .compareTo(new BigDecimal("18000.00")));
    }

    @Test
    void deliveryCannotExceedCompanyStock() {
        assertThrows(IllegalArgumentException.class,
                () -> service.recordDelivery(delivery("201.000")));
        assertEquals(0, customers.findById(customerId).orElseThrow().getBalance().compareTo(BigDecimal.ZERO));
    }

    @Test
    void editingIndependentStallPreservesDebtAndTransactionHistory() {
        Sale delivery = service.recordDelivery(delivery("50.000"));
        String oldContact = customers.findById(customerId).orElseThrow().getPhone();
        IndependentStallForm form = new IndependentStallForm();
        form.setName("  Updated Marife Stall  ");
        form.setPhone("  EDIT_" + UUID.randomUUID().toString().substring(0, 12) + "  ");

        service.updateStall(customerId, form);

        Customer updated = customers.findById(customerId).orElseThrow();
        assertEquals("Updated Marife Stall", updated.getName());
        assertEquals(form.getPhone().trim(), updated.getPhone());
        assertEquals(0, updated.getBalance().compareTo(new BigDecimal("9000.00")));
        assertEquals(delivery.getId(), sales.findById(delivery.getId()).orElseThrow().getId());
        assertEquals(customerId, sales.findById(delivery.getId()).orElseThrow().getCustomer().getId());
        assertEquals(0, products.findById(productId).orElseThrow().getStockKg()
                .compareTo(new BigDecimal("150.000")));
        assertFalse(customers.existsByPhone(oldContact));
        assertEquals(CustomerType.INDEPENDENT_STALL, updated.getCustomerType());
    }

    @Test
    void editingStallRejectsContactUsedByAnotherAccount() {
        String originalName = customers.findById(customerId).orElseThrow().getName();
        String originalContact = customers.findById(customerId).orElseThrow().getPhone();
        Customer retail = customers.save(new Customer(
                "Retail " + UUID.randomUUID(), "RET_" + UUID.randomUUID(), CustomerType.RETAIL));
        IndependentStallForm form = new IndependentStallForm();
        form.setName("Changed Name");
        form.setPhone(retail.getPhone());

        assertThrows(IllegalArgumentException.class, () -> service.updateStall(customerId, form));
        Customer unchanged = customers.findById(customerId).orElseThrow();
        assertEquals(originalName, unchanged.getName());
        assertEquals(originalContact, unchanged.getPhone());
    }

    @Test
    void retailCustomerCannotBeEditedThroughIndependentStallFlow() {
        Customer retail = customers.save(new Customer(
                "Retail " + UUID.randomUUID(), "RET_" + UUID.randomUUID(), CustomerType.RETAIL));
        IndependentStallForm form = new IndependentStallForm();
        form.setName("Not allowed");
        form.setPhone(retail.getPhone());
        assertThrows(IllegalArgumentException.class, () -> service.stall(retail.getId()));
        assertThrows(IllegalArgumentException.class, () -> service.updateStall(retail.getId(), form));
    }

    @Test
    void adminCanOpenEditPageButCashierCannot() throws Exception {
        mvc.perform(get("/independent-stalls/" + customerId + "/edit")
                        .with(user("admin").roles("ADMIN")))
                .andExpect(status().isOk());
        mvc.perform(get("/independent-stalls/" + customerId + "/edit")
                        .with(user("cashier").roles("CASHIER")))
                .andExpect(status().isForbidden());
        mvc.perform(get("/independent-stalls/999999999/edit")
                        .with(user("admin").roles("ADMIN")))
                .andExpect(status().isNotFound());
    }

    @Test
    void adminCanSaveEditsViaFormButCashierCannot() throws Exception {
        String phone = "WEB_" + UUID.randomUUID();
        mvc.perform(post("/independent-stalls/" + customerId + "/update")
                        .with(user("admin").roles("ADMIN"))
                        .with(csrf())
                        .param("name", "Updated Via Web")
                        .param("phone", phone))
                .andExpect(status().is3xxRedirection());
        assertEquals("Updated Via Web", customers.findById(customerId).orElseThrow().getName());
        assertEquals(phone, customers.findById(customerId).orElseThrow().getPhone());

        mvc.perform(post("/independent-stalls/" + customerId + "/update")
                        .with(user("cashier").roles("CASHIER"))
                        .with(csrf())
                        .param("name", "Forbidden Edit")
                        .param("phone", phone))
                .andExpect(status().isForbidden());
        assertEquals("Updated Via Web", customers.findById(customerId).orElseThrow().getName());
    }

    @Test
    void cashierCannotAccessIndependentStallManagement() throws Exception {
        mvc.perform(get("/independent-stalls").with(user("cashier").roles("CASHIER")))
                .andExpect(status().isForbidden());
    }

    @Test
    void adminCanAccessIndependentStallManagement() throws Exception {
        mvc.perform(get("/independent-stalls").with(user("admin").roles("ADMIN")))
                .andExpect(status().isOk());
    }
}
