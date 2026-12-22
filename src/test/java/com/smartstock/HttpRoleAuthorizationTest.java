
package com.smartstock;

import com.smartstock.model.CreditPayment;
import com.smartstock.model.Customer;
import com.smartstock.model.PaymentMethod;
import com.smartstock.model.Sale;
import com.smartstock.model.WholeChicken;
import com.smartstock.model.LocationInventory;
import com.smartstock.model.StockLocation;
import com.smartstock.model.StockMovement;
import com.smartstock.model.MovementType;
import com.smartstock.repository.StockLocationRepository;
import com.smartstock.service.LocationBalanceHistory;
import com.smartstock.repository.ProductRepository;
import com.smartstock.repository.SaleRepository;
import com.smartstock.service.DashboardForecastService.Forecast;
import com.smartstock.service.LegacyInventoryMigration;
import com.smartstock.service.ReportService.RevenuePoint;
import com.smartstock.service.ReportService.RevenueTrend;
import com.smartstock.service.ReportService.Kpi;

import jakarta.persistence.EntityManager;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;

import org.springframework.beans.factory.annotation.Autowired;

import org.springframework.boot.test.autoconfigure.web.servlet.AutoConfigureMockMvc;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.mock.mockito.MockBean;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.mock.web.MockHttpSession;

import org.springframework.security.core.userdetails.UserDetailsService;

import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.transaction.annotation.Transactional;

import javax.sql.DataSource;
import java.math.BigDecimal;
import java.sql.Connection;
import java.time.LocalDate;
import java.time.ZoneId;
import java.util.List;

import static org.hamcrest.Matchers.containsString;
import static org.hamcrest.Matchers.not;
import static org.junit.jupiter.api.Assertions.*;

import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.csrf;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.user;

import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;

import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.content;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.model;

@SpringBootTest(
        webEnvironment = SpringBootTest.WebEnvironment.MOCK,
        properties = {
                "spring.datasource.url=jdbc:h2:mem:smartstock_test;DB_CLOSE_DELAY=-1",
                "spring.jpa.hibernate.ddl-auto=create-drop"
        }
)
@ActiveProfiles("test")
@AutoConfigureMockMvc
public class HttpRoleAuthorizationTest {

    @Autowired
    private MockMvc mvc;

    @Autowired
    private DataSource dataSource;

    @Autowired private ProductRepository products;
    @Autowired private SaleRepository sales;
    @Autowired private JdbcTemplate jdbc;
    @Autowired private EntityManager entityManager;
    @Autowired private StockLocationRepository locations;
    @Autowired private LocationBalanceHistory balanceHistory;

    @MockBean
    private LegacyInventoryMigration legacyInventoryMigration;

    @MockBean(name = "temporaryAdminService")
    private UserDetailsService temporaryAdminService;

    @BeforeEach
    void verifyDatabaseIsolation() throws Exception {
        try (Connection connection = dataSource.getConnection()) {
            String url = connection.getMetaData().getURL();

            assertNotNull(url);
            assertTrue(
                    url.startsWith("jdbc:h2:mem:smartstock_test"),
                    "Unsafe database URL: " + url
            );
        }
    }

    @Test
    @Transactional
    void legacyHistoryUsesTheUnloggedOpeningBalanceAndMatchesTheCard() throws Exception {
        var legacy = locations.findByCode("LEGACY").orElseGet(() ->
                locations.save(new StockLocation("LEGACY", "Legacy / Unassigned Inventory", "STORAGE")));
        var product = products.save(new WholeChicken("LEGACY_HISTORY", "Legacy balance chicken",
                new BigDecimal("200.00"), new BigDecimal("5.000")));
        product.changeStock(new BigDecimal("472.050"));
        product.setCostPerKg(new BigDecimal("100.00"));
        var balance = new LocationInventory(legacy, product);
        balance.changeStock(new BigDecimal("89.250"));
        entityManager.persist(balance);
        var movement = new StockMovement(product, MovementType.STOCK_OUT, new BigDecimal("10.750"), "Transfer out");
        movement.assignLocation(legacy);
        entityManager.persist(movement);
        var today = LocalDate.now(LocationBalanceHistory.MANILA);

        var days = balanceHistory.read(legacy.getId(), product.getId(), today.minusDays(6), today);
        assertEquals(new BigDecimal("100.000"), days.getFirst().opening());
        assertEquals(new BigDecimal("100.000"), days.get(5).closing());
        assertEquals(days.get(5).closing(), days.getLast().opening());
        assertEquals(balance.getStockKg(), days.getLast().closing());
        assertEquals(new BigDecimal("10.750"), days.getLast().otherOut());
        var sale = new Sale(product, null, new BigDecimal("40.000"), PaymentMethod.CASH);
        sales.saveAndFlush(sale);
        jdbc.update("update sale set business_date = ? where id = ?", today.minusDays(1), sale.getId());
        mvc.perform(get("/locations").with(user("admin").roles("ADMIN")))
                .andExpect(status().isOk()).andExpect(content().string(containsString("89.250 kg")));
        mvc.perform(get("/locations").with(user("manager").roles("MANAGER"))
                        .param("history", legacy.getId().toString()).param("from", today.minusDays(6).toString())
                        .param("to", today.minusDays(1).toString()))
                .andExpect(status().isOk())
                .andExpect(content().string(containsString("Balance unchanged at 100.000 kg")))
                .andExpect(content().string(containsString("Show daily rows")))
                .andExpect(content().string(not(containsString("data-location-trend"))));
        mvc.perform(get("/locations").with(user("admin").roles("ADMIN"))
                        .param("tab", "reconciliation").param("excludeLegacy", "true"))
                .andExpect(status().isOk())
                .andExpect(content().string(containsString("Excluding LEGACY")))
                .andExpect(content().string(containsString("Last counted")));
        var dashboard = mvc.perform(get("/dashboard").with(user("admin").roles("ADMIN")))
                .andExpect(status().isOk())
                .andExpect(model().attribute("currentStockKg", new BigDecimal("382.800")))
                .andExpect(model().attribute("stockCostValue", new BigDecimal("38280.00")))
                .andReturn();
        var forecast = (Forecast) dashboard.getModelAndView().getModel().get("forecast");
        assertTrue(forecast.products().stream().noneMatch(item -> item.sku().equals(product.getSku())));
    }

    @Test
    @Transactional
    void adminDashboardForecastUsesCompletedBusinessDaysAndCurrentStock() throws Exception {
        var product = new WholeChicken("FORECAST_TEST", "Forecast chicken",
                new BigDecimal("200.00"), new BigDecimal("5.000"));
        product.setCostPerKg(new BigDecimal("150.00"));
        product.changeStock(new BigDecimal("12.000"));
        products.saveAndFlush(product);
        LocalDate today = LocalDate.now(ZoneId.of("Asia/Manila"));

        var backdated = sales.saveAndFlush(new Sale(product, null, new BigDecimal("10.000"), PaymentMethod.CASH));
        var legacy = sales.saveAndFlush(new Sale(product, null, new BigDecimal("10.000"), PaymentMethod.CASH));
        var outside = sales.saveAndFlush(new Sale(product, null, new BigDecimal("100.000"), PaymentMethod.CASH));
        sales.saveAndFlush(new Sale(product, null, new BigDecimal("100.000"), PaymentMethod.CASH));
        jdbc.update("update sale set business_date = ? where id = ?", today.minusDays(28), backdated.getId());
        jdbc.update("update sale set business_date = null, sold_at = ? where id = ?",
                today.minusDays(1).atStartOfDay(), legacy.getId());
        jdbc.update("update sale set business_date = ? where id = ?", today.minusDays(29), outside.getId());

        for (int daysAgo : List.of(4, 7, 11, 15, 19, 23)) {
            var entry = sales.saveAndFlush(new Sale(product, null, new BigDecimal("10.000"), PaymentMethod.CASH));
            jdbc.update("update sale set business_date = ? where id = ?", today.minusDays(daysAgo), entry.getId());
        }

        var result = mvc.perform(get("/dashboard").with(user("admin").roles("ADMIN"))
                        .param("date", today.minusMonths(2).toString()))
                .andExpect(status().isOk())
                .andExpect(content().string(containsString("SmartStock AI Insights")))
                .andExpect(content().string(containsString("Next 7 days forecast")))
                .andExpect(content().string(containsString("Cebu time (PHT)")))
                .andExpect(content().string(containsString("Forecast chicken")))
                .andExpect(content().string(containsString("8.000 kg short")))
                .andReturn();
        var html = result.getResponse().getContentAsString(java.nio.charset.StandardCharsets.UTF_8);
        int dataStart = html.indexOf("id=\"brief-data\"");
        var data = new com.fasterxml.jackson.databind.ObjectMapper().readTree(
                html.substring(html.indexOf('>', dataStart) + 1, html.indexOf("</script>", dataStart)));
        assertEquals(8.0, data.path("forecast").get(0).path("shortfallKg").asDouble());
        assertTrue(data.path("snapshot").path("lots").isArray());
        var forecast = (Forecast) result.getModelAndView().getModel().get("forecast");
        assertEquals(today.plusDays(1), forecast.start());
        assertEquals(today.plusDays(7), forecast.end());
        assertEquals(new BigDecimal("4000.00"), forecast.projectedSales());
        assertEquals(new BigDecimal("20.000"), forecast.projectedDemandKg());
        assertEquals(1, forecast.productsWithShortfall());
        assertEquals(new BigDecimal("8.000"), forecast.products().getFirst().shortfallKg());
        assertEquals(new BigDecimal("4.2"), forecast.products().getFirst().daysOfStock());

        mvc.perform(get("/dashboard").with(user("manager").roles("MANAGER")))
                .andExpect(status().isOk())
                .andExpect(model().attributeDoesNotExist("forecast", "insights"))
                .andExpect(content().string(not(containsString("brief-data"))))
                .andExpect(content().string(not(containsString("Next 7 days forecast"))));
    }

    @Test
    @Transactional
    void dashboardKpisAndRevenueTrendShareTheFullSelectedMonths() throws Exception {
        var product = new WholeChicken("REVENUE_RANGE", "Revenue range chicken",
                new BigDecimal("200.00"), new BigDecimal("5.000"));
        product.setCostPerKg(new BigDecimal("150.00"));
        products.saveAndFlush(product);
        var september = sales.saveAndFlush(new Sale(product, null, new BigDecimal("2.000"), PaymentMethod.CASH));
        var november = sales.saveAndFlush(new Sale(product, null, new BigDecimal("3.000"), PaymentMethod.GCASH));
        var customer = new Customer("Dashboard range customer", "dashboard-range");
        entityManager.persist(customer);
        var december = sales.saveAndFlush(new Sale(product, customer, new BigDecimal("4.000"), PaymentMethod.CREDIT));
        var january = sales.saveAndFlush(new Sale(product, null, new BigDecimal("1.000"), PaymentMethod.CASH));
        var repayment = new CreditPayment(customer, new BigDecimal("100.00"), PaymentMethod.CASH);
        entityManager.persist(repayment);
        jdbc.update("update sale set business_date = ? where id = ?", LocalDate.of(2025, 9, 1), september.getId());
        jdbc.update("update sale set business_date = null, sold_at = ? where id = ?",
                LocalDate.of(2025, 11, 30).atTime(23, 59), november.getId());
        jdbc.update("update sale set business_date = ? where id = ?", LocalDate.of(2025, 12, 31), december.getId());
        jdbc.update("update sale set business_date = null, sold_at = ? where id = ?",
                LocalDate.of(2026, 1, 1).atStartOfDay(), january.getId());
        jdbc.update("update credit_payment set business_date = null, paid_at = ? where id = ?",
                LocalDate.of(2025, 12, 31).atTime(23, 59), repayment.getId());
        jdbc.update("insert into expense (category, amount, description, incurred_at) values (?, ?, ?, ?)",
                "Transport", new BigDecimal("25.00"), "Closing delivery", LocalDate.of(2025, 11, 30).atTime(23, 59));
        entityManager.clear();

        var result = mvc.perform(get("/dashboard").with(user("admin").roles("ADMIN"))
                        .param("date", "2025-12-01").param("revenueFrom", "2025-09").param("revenueTo", "2025-11"))
                .andExpect(status().isOk())
                .andExpect(model().attribute("revenue", new BigDecimal("1000.00")))
                .andExpect(model().attribute("collected", new BigDecimal("1000.00")))
                .andExpect(model().attribute("cost", new BigDecimal("750.00")))
                .andExpect(model().attribute("gross", new BigDecimal("250.00")))
                .andExpect(model().attribute("expenses", new BigDecimal("25.00")))
                .andExpect(model().attribute("estimatedResult", new BigDecimal("225.00")))
                .andExpect(content().string(containsString("₱1,000.00")))
                .andExpect(content().string(containsString("data-revenue=\"0.00\"")))
                .andExpect(content().string(containsString("action=\"/dashboard\"")))
                .andReturn();
        var trend = (RevenueTrend) result.getModelAndView().getModel().get("revenueTrend");
        assertEquals(List.of("Sep 25", "Oct 25", "Nov 25"), trend.points().stream().map(RevenuePoint::label).toList());
        assertEquals(List.of(new BigDecimal("400.00"), new BigDecimal("0.00"), new BigDecimal("600.00")),
                trend.points().stream().map(RevenuePoint::amount).toList());
        assertEquals(trend.points().stream().map(RevenuePoint::amount).reduce(BigDecimal.ZERO, BigDecimal::add),
                trend.total());

        var octoberThroughDecember = mvc.perform(get("/dashboard").with(user("admin").roles("ADMIN"))
                        .param("date", "2025-12-01").param("revenueFrom", "2025-10").param("revenueTo", "2025-12"))
                .andExpect(status().isOk()).andReturn();
        var quarter = (RevenueTrend) octoberThroughDecember.getModelAndView().getModel().get("revenueTrend");
        assertEquals(List.of("Oct 25", "Nov 25", "Dec 25"), quarter.points().stream().map(RevenuePoint::label).toList());
        assertEquals(new BigDecimal("1400.00"), quarter.total());

        var session = (MockHttpSession) result.getRequest().getSession(false);
        var singleMonth = "/dashboard?revenueFrom=2025-11&revenueTo=2025-11";
        for (int attempt = 0; attempt < 2; attempt++) {
            var single = mvc.perform(get(singleMonth).session(session).with(user("admin").roles("ADMIN")))
                    .andExpect(status().isOk())
                    .andExpect(content().string(containsString("name=\"from\" value=\"2025-11-01\"")))
                    .andExpect(content().string(containsString("name=\"to\" value=\"2025-11-30\"")))
                    .andReturn();
            var monthTrend = (RevenueTrend) single.getModelAndView().getModel().get("revenueTrend");
            assertTrue(monthTrend.daily());
            assertEquals(30, monthTrend.points().size());
            assertEquals(new RevenuePoint(LocalDate.of(2025, 11, 30), "30 Nov", new BigDecimal("600.00"), "₱600.00"),
                    monthTrend.points().getLast());
        }

        var earlierReportDate = mvc.perform(get("/dashboard").with(user("admin").roles("ADMIN"))
                        .param("date", "2025-11-29").param("revenueFrom", "2025-11").param("revenueTo", "2025-12"))
                .andExpect(status().isOk())
                .andExpect(model().attribute("revenue", new BigDecimal("1400.00")))
                .andExpect(model().attribute("collected", new BigDecimal("700.00")))
                .andExpect(model().attribute("creditSales", new BigDecimal("800.00")))
                .andExpect(content().string(containsString("id=\"trendChart\"")))
                .andReturn();
        var fullTrend = (RevenueTrend) earlierReportDate.getModelAndView().getModel().get("revenueTrend");
        assertEquals(List.of("Nov 25", "Dec 25"), fullTrend.points().stream().map(RevenuePoint::label).toList());
        assertEquals(new BigDecimal("1400.00"), fullTrend.total());
        var kpis = (List<?>) earlierReportDate.getModelAndView().getModel().get("dashboardKpis");
        assertEquals(new BigDecimal("250.0"), ((Kpi) kpis.getFirst()).change());

        mvc.perform(get("/dashboard").with(user("admin").roles("ADMIN"))
                        .param("revenueFrom", "2025-08").param("revenueTo", "2025-08"))
                .andExpect(status().isOk())
                .andExpect(content().string(containsString("No sales recorded in this period")))
                .andExpect(content().string(containsString("No recorded revenue for this range.")))
                .andExpect(content().string(not(containsString("id=\"trendChart\""))));

        var day = mvc.perform(get("/dashboard").with(user("admin").roles("ADMIN"))
                        .param("from", "2025-11-30").param("to", "2025-11-30"))
                .andExpect(status().isOk())
                .andExpect(model().attribute("revenue", new BigDecimal("600.00")))
                .andExpect(model().attribute("categoryTotal", new BigDecimal("600.00")))
                .andExpect(model().attribute("expenses", new BigDecimal("25.00")))
                .andExpect(content().string(containsString("Daily breakdown")))
                .andReturn();
        var dailyTrend = (RevenueTrend) day.getModelAndView().getModel().get("revenueTrend");
        assertEquals(1, dailyTrend.points().size());
        assertEquals("30 Nov", dailyTrend.points().getFirst().label());

        var twoDays = mvc.perform(get("/dashboard").with(user("admin").roles("ADMIN"))
                        .param("from", "2025-11-29").param("to", "2025-11-30"))
                .andExpect(status().isOk()).andReturn();
        var dailyPoints = ((RevenueTrend) twoDays.getModelAndView().getModel().get("revenueTrend")).points();
        assertEquals(List.of(new BigDecimal("0.00"), new BigDecimal("600.00")),
                dailyPoints.stream().map(RevenuePoint::amount).toList());

        mvc.perform(get("/dashboard/export").with(user("manager").roles("MANAGER"))
                        .param("from", "2025-11-30").param("to", "2025-11-30"))
                .andExpect(status().isOk())
                .andExpect(content().contentTypeCompatibleWith("text/csv"))
                .andExpect(content().string(containsString("Daily revenue,\"30 Nov\",600.00")))
                .andExpect(content().string(containsString("Closing delivery")))
                .andExpect(content().string(not(containsString("31 Dec"))));

        mvc.perform(get("/dashboard").with(user("admin").roles("ADMIN"))
                        .param("revenueFrom", "2025-11").param("revenueTo", "2025-09"))
                .andExpect(status().isOk())
                .andExpect(model().attributeExists("revenueRangeError"));
    }

    @Test
    void dashboardDefaultsToMonthToDateAndRejectsReversedDates() throws Exception {
        LocalDate today = LocalDate.now(ZoneId.of("Asia/Manila"));
        mvc.perform(get("/dashboard").with(user("admin").roles("ADMIN")))
                .andExpect(status().isOk())
                .andExpect(model().attribute("preset", "month"))
                .andExpect(model().attribute("periodStart", today.withDayOfMonth(1)))
                .andExpect(model().attribute("periodLastDay", today));
        mvc.perform(get("/dashboard").with(user("admin").roles("ADMIN"))
                        .param("from", "2025-12-02").param("to", "2025-12-01"))
                .andExpect(status().isOk())
                .andExpect(content().string(containsString("From must be on or before To.")));
        mvc.perform(get("/dashboard/export").with(user("admin").roles("ADMIN"))
                        .param("from", "2025-12-02").param("to", "2025-12-01"))
                .andExpect(status().isBadRequest());
        mvc.perform(get("/dashboard/export").with(user("cashier").roles("CASHIER")))
                .andExpect(status().isForbidden());
    }

    @Test
    void lastThirtyDaysPresetUsesExactBusinessDates() throws Exception {
        LocalDate today = LocalDate.now(ZoneId.of("Asia/Manila"));
        mvc.perform(get("/dashboard").with(user("admin").roles("ADMIN"))
                        .param("preset", "last30")
                        .param("revenueFrom", "2024-01").param("revenueTo", "2024-06"))
                .andExpect(status().isOk())
                .andExpect(model().attribute("periodStart", today.minusDays(29)))
                .andExpect(model().attribute("periodLastDay", today));
    }

    // Checks that security does not reject the request.
    // Controller validation errors are separate from authorization.
    private void allowedGet(String path, String role)
            throws Exception {

        int statusCode = mvc.perform(
                get(path).with(user("testuser").roles(role))
        ).andReturn().getResponse().getStatus();

        assertNotEquals(401, statusCode);
        assertNotEquals(403, statusCode);
        assertNotEquals(302, statusCode);
    }

    private void deniedGet(String path, String role)
            throws Exception {

        mvc.perform(
                get(path).with(user("testuser").roles(role))
        ).andExpect(status().isForbidden());
    }

    private void allowedPost(String path, String role)
            throws Exception {

        int statusCode = mvc.perform(
                post(path)
                        .with(user("testuser").roles(role))
                        .with(csrf())
        ).andReturn().getResponse().getStatus();

        assertNotEquals(401, statusCode);
        assertNotEquals(403, statusCode);
    }

    private void deniedPost(String path, String role)
            throws Exception {

        mvc.perform(
                post(path)
                        .with(user("testuser").roles(role))
                        .with(csrf())
        ).andExpect(status().isForbidden());
    }

    @Test
    void anonymousEmployeeAccessRedirectsToLogin()
            throws Exception {

        mvc.perform(get("/employees"))
                .andExpect(status().is3xxRedirection());
    }

    @Test
    void cashierCannotManageEmployees() throws Exception {
        deniedGet("/employees", "CASHIER");
    }

    @Test
    void managerCannotManageEmployees() throws Exception {
        deniedGet("/employees", "MANAGER");
    }

    @Test
    void adminCanAccessEmployeeAdministration()
            throws Exception {
        allowedGet("/employees", "ADMIN");
    }

    @Test
    void cashierCanSubmitRemittance() throws Exception {
        allowedPost("/remittances/submit", "CASHIER");
    }

    @Test
    void cashierCannotVerifyRemittance() throws Exception {
        deniedPost("/remittances/verify", "CASHIER");
    }

    @Test
    void managerCanVerifyRemittance() throws Exception {
        allowedPost("/remittances/verify", "MANAGER");
    }

    @Test
    void adminCanVerifyRemittance() throws Exception {
        allowedPost("/remittances/verify", "ADMIN");
    }

    @Test
    void cashierCannotDispatchStock() throws Exception {
        deniedPost("/transfers/dispatch", "CASHIER");
    }

    @Test
    void senderCanDispatchStock() throws Exception {
        allowedPost("/transfers/dispatch", "SENDER");
    }

    @Test
    void missingCsrfTokenIsRejected() throws Exception {

        mvc.perform(
                post("/remittances/submit")
                        .with(user("cashier").roles("CASHIER"))
        ).andExpect(status().isForbidden());
    }

    // Dashboard security

    @Test
    void cashierCannotViewFinancialDashboard() throws Exception {
        deniedGet("/dashboard", "CASHIER");
    }

    @Test
    void auditorCannotViewFinancialDashboard() throws Exception {
        deniedGet("/dashboard", "AUDITOR");
    }

    @Test
    void receiverCannotViewFinancialDashboard() throws Exception {
        deniedGet("/dashboard", "RECEIVER");
    }

    @Test
    void managerCanViewFinancialDashboard() throws Exception {
        allowedGet("/dashboard", "MANAGER");
    }

    @Test
    void adminCanViewFinancialDashboard() throws Exception {
        allowedGet("/dashboard", "ADMIN");
    }

    // Sales visibility

    @Test
    void cashierCanViewSalesFromAllStalls() throws Exception {
        allowedGet("/sales", "CASHIER");
    }

    @Test
    void auditorCanViewSalesReadOnly() throws Exception {
        allowedGet("/sales", "AUDITOR");
    }

    @Test
    void senderCannotViewSales() throws Exception {
        deniedGet("/sales", "SENDER");
    }

    @Test
    void receiverCannotViewSales() throws Exception {
        deniedGet("/sales", "RECEIVER");
    }

    @Test
    void auditorReceives404ForMissingReceipt() throws Exception {

        mvc.perform(
                get("/sales/999999")
                        .with(user("auditor").roles("AUDITOR"))
        ).andExpect(status().isNotFound());
    }

    @Test
    void senderCannotViewSalesReceipts() throws Exception {
        deniedGet("/sales/999999", "SENDER");
    }

    @Test
    void adminMayOpenSaleCreationForm() throws Exception {
        allowedGet("/sales/new", "ADMIN");
    }

    @Test
    void adminMaySubmitSaleFormForValidation() throws Exception {
        allowedPost("/sales/save", "ADMIN");
    }

    @Test
    void managerCannotCreateSales() throws Exception {
        deniedGet("/sales/new", "MANAGER");
        deniedPost("/sales/save", "MANAGER");
    }

    // Auditors must not record sales

    @Test
    void auditorCannotOpenSaleCreationForm() throws Exception {
        deniedGet("/sales/new", "AUDITOR");
    }

    @Test
    void auditorCannotCreateSale() throws Exception {
        deniedPost("/sales/save", "AUDITOR");
    }

    @Test
    void auditorCannotCreateCustomer() throws Exception {
        deniedPost("/customers/save", "AUDITOR");
    }

    @Test
    void auditorCannotRecordCustomerPayment() throws Exception {
        deniedPost("/payments/save", "AUDITOR");
    }

    // Customer information

    @Test
    void cashierCanViewCustomers() throws Exception {
        allowedGet("/customers", "CASHIER");
    }

    @Test
    void auditorCanViewCustomersReadOnly() throws Exception {
        allowedGet("/customers", "AUDITOR");
    }

    @Test
    void senderCannotViewCustomers() throws Exception {
        deniedGet("/customers", "SENDER");
    }

    @Test
    void receiverCannotViewCustomers() throws Exception {
        deniedGet("/customers", "RECEIVER");
    }

    // Inventory visibility

    @Test
    void auditorCanViewInventoryHistory() throws Exception {
        allowedGet("/inventory", "AUDITOR");
    }

    @Test
    void senderCanViewInventoryHistory() throws Exception {
        allowedGet("/inventory", "SENDER");
    }

    @Test
    void receiverCanViewInventoryHistory() throws Exception {
        allowedGet("/inventory", "RECEIVER");
    }

    @Test
    void cashierCannotViewInventoryHistory() throws Exception {
        deniedGet("/inventory", "CASHIER");
    }

    // Supplier administration

    @Test
    void anonymousCannotViewSuppliers() throws Exception {
        mvc.perform(get("/suppliers"))
                .andExpect(status().is3xxRedirection());
    }

    @Test
    void adminCanViewSuppliers() throws Exception {
        allowedGet("/suppliers", "ADMIN");
    }

    @Test
    void adminCanOpenSupplierRegistrationForm() throws Exception {
        allowedGet("/suppliers/new", "ADMIN");
    }

    @Test
    void adminCanReachSupplierCreateEndpoint() throws Exception {
        // Empty input may return HTTP 400.
        // This test verifies authorization, not input validation.
        allowedPost("/suppliers/save", "ADMIN");
    }

    @Test
    void supplierCreateRequiresCsrfToken() throws Exception {
        mvc.perform(
                post("/suppliers/save")
                        .with(user("admin").roles("ADMIN"))
        ).andExpect(status().isForbidden());
    }

    @ParameterizedTest(
            name = "Non-admin role {0} cannot manage suppliers"
    )
    @ValueSource(strings = {
            "MANAGER",
            "AUDITOR",
            "CASHIER",
            "SENDER",
            "RECEIVER"
    })
    void nonAdminRolesCannotAccessSupplierAdministration(
            String role) throws Exception {

        // Supplier listing
        deniedGet("/suppliers", role);

        // Supplier registration form
        deniedGet("/suppliers/new", role);

        // Supplier editing form
        deniedGet("/suppliers/999999/edit", role);

        // Supplier creation
        deniedPost("/suppliers/save", role);

        // Supplier updates
        deniedPost("/suppliers/999999/save", role);

        // Supplier deactivation
        deniedPost("/suppliers/999999/deactivate", role);

        // Supplier reactivation
        deniedPost("/suppliers/999999/activate", role);
    }

    // Default deny behavior

    @Test
    void unknownAuthenticatedEndpointIsDenied()
            throws Exception {
        deniedGet("/unapproved-security-test-route", "ADMIN");
    }

    @Test
    void cashierCanAccessSharedProductCatalog()
            throws Exception {
        allowedGet("/products", "CASHIER");
    }

    @Test
    void receiverCanAccessSharedProductCatalog()
            throws Exception {
        allowedGet("/products", "RECEIVER");
    }

    @Test
    void notificationInboxRequiresCsrfAndIgnoresUnavailableKeys() throws Exception {
        mvc.perform(get("/notifications").param("inbox", "true").with(user("admin").roles("ADMIN")))
                .andExpect(status().isOk())
                .andExpect(content().string(containsString("inbox-feed")))
                .andExpect(content().string(containsString("_csrf")));
        mvc.perform(post("/notifications/read").param("keys", "missing").with(user("admin").roles("ADMIN")))
                .andExpect(status().isForbidden());
        mvc.perform(post("/notifications/read").param("keys", "missing").with(csrf())
                        .with(user("admin").roles("ADMIN")))
                .andExpect(status().isOk())
                .andExpect(content().string(containsString("\"updated\":0")));
    }
}
