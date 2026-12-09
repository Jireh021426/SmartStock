package com.smartstock;

import com.smartstock.model.Customer;
import com.smartstock.model.CustomerType;
import com.smartstock.model.Employee;
import com.smartstock.model.EmployeeRole;
import com.smartstock.repository.CustomerRepository;
import com.smartstock.repository.EmployeeRepository;
import com.smartstock.service.LegacyInventoryMigration;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.AutoConfigureMockMvc;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.mock.mockito.MockBean;
import org.springframework.security.core.userdetails.UserDetailsService;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.MvcResult;
import java.util.HashSet;
import java.util.List;
import java.util.Set;
import java.util.UUID;

import static org.junit.jupiter.api.Assertions.*;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.user;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.csrf;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

@SpringBootTest(
        webEnvironment = SpringBootTest.WebEnvironment.MOCK,
        properties = {
                "spring.datasource.url=jdbc:h2:mem:smartstock_test;DB_CLOSE_DELAY=-1",
                "spring.jpa.hibernate.ddl-auto=create-drop",
                "spring.sql.init.mode=never",
                "smartstock.migration.enabled=false"
        }
)
@AutoConfigureMockMvc
@ActiveProfiles("test")
class EmployeePaginationTest {

    @Autowired private MockMvc mvc;
    @Autowired private EmployeeRepository employeeRepository;
    @Autowired private CustomerRepository customerRepository;

    @MockBean private LegacyInventoryMigration legacyInventoryMigration;
    @MockBean(name = "temporaryAdminService")
    private UserDetailsService temporaryAdminService;

    private MvcResult request(String page, String size) throws Exception {
        var builder = get("/employees").with(user("admin").roles("ADMIN"));
        if (page != null) builder.param("page", page);
        if (size != null) builder.param("size", size);
        return mvc.perform(builder).andExpect(status().isOk()).andReturn();
    }

    private Object attr(MvcResult result, String key) {
        assertNotNull(result.getModelAndView());
        return result.getModelAndView().getModel().get(key);
    }

    @Test
    void defaultSizeAndAllowedSizeAreEnforced() throws Exception {
        assertEquals(10, attr(request(null, null), "pageSize"));
        assertEquals(5, attr(request("0", "5"), "pageSize"));
        assertEquals(20, attr(request("0", "20"), "pageSize"));
        assertEquals(50, attr(request("0", "50"), "pageSize"));
        assertEquals(10, attr(request("0", "99999"), "pageSize"));
        assertEquals(10, attr(request("0", "-2"), "pageSize"));
    }

    @Test
    void negativeAndOverlargePageNumbersAreClamped() throws Exception {
        assertEquals(0, attr(request("-7", "10"), "currentPage"));
        MvcResult result = request("999", "10");
        int current = (Integer) attr(result, "currentPage");
        int total = (Integer) attr(result, "totalPages");
        assertTrue(total == 0 || current < total);
    }

    @Test
    void employeePagesDoNotRepeatEmployees() throws Exception {
        String seed = UUID.randomUUID().toString().replace("-", "").substring(0, 12);
        for (int i = 0; i < 13; i++) {
            employeeRepository.save(new Employee(
                    String.format("Pagination Person %02d", i),
                    "page_" + seed + "_" + i,
                    "TestHashNotUsedForAuthentication",
                    EmployeeRole.ADMIN,
                    null));
        }
        employeeRepository.flush();

        Set<Long> seen = new HashSet<>();
        long total = employeeRepository.count();
        int pages = (int) ((total + 4) / 5);
        assertTrue(pages >= 3);
        for (int page = 0; page < pages; page++) {
            MvcResult result = request(Integer.toString(page), "5");
            @SuppressWarnings("unchecked")
            List<Employee> rows = (List<Employee>) attr(result, "employees");
            assertTrue(rows.size() <= 5);
            assertEquals(total, ((Number) attr(result, "totalEmployees")).longValue());
            assertTrue(((List<?>) attr(result, "pageNumbers")).size() <= 7);
            for (Employee employee : rows) {
                assertTrue(seen.add(employee.getId()), "Employee repeated across pages");
            }
        }
        assertEquals(total, seen.size());
    }

    @Test
    void nonAdminCannotListEmployees() throws Exception {
        mvc.perform(get("/employees").with(user("cashier").roles("CASHIER")))
                .andExpect(status().isForbidden());
    }

    @Test
    void searchFindsEmployeesOnOtherPages() throws Exception {
        String token = "Filter" + UUID.randomUUID().toString().replace("-", "").substring(0, 10);
        Employee employee = employeeRepository.saveAndFlush(new Employee(
                token + " Tester", "search_" + token.toLowerCase(),
                "UnusedHash", EmployeeRole.MANAGER, null));
        var found = mvc.perform(get("/employees")
                .with(user("admin").roles("ADMIN"))
                .param("q", token.toLowerCase()).param("size", "5"))
                .andExpect(status().isOk()).andReturn();
        @SuppressWarnings("unchecked")
        List<Employee> matches = (List<Employee>) attr(found, "employees");
        assertTrue(matches.stream().anyMatch(e -> e.getId().equals(employee.getId())));
        assertEquals(1L, ((Number) attr(found, "totalEmployees")).longValue());
        assertEquals(5, attr(found, "pageSize"));
    }

    @Test
    void partialRoleSearchIsServerSide() throws Exception {
        String tag = "Role" + UUID.randomUUID().toString().substring(0, 8);
        Employee cashier = employeeRepository.saveAndFlush(new Employee(
                tag + " Employee", "role_" + tag.toLowerCase(),
                "UnusedHash", EmployeeRole.CASHIER, null));
        var result = mvc.perform(get("/employees")
                .with(user("admin").roles("ADMIN"))
                .param("q", "cash")).andExpect(status().isOk()).andReturn();
        @SuppressWarnings("unchecked")
        List<Employee> found = (List<Employee>) attr(result, "employees");
        assertTrue(found.stream().anyMatch(e -> e.getId().equals(cashier.getId())));
        assertTrue(found.stream().allMatch(e ->
                e.getRole() == EmployeeRole.CASHIER
                || e.getFullName().toLowerCase().contains("cash")
                || e.getUsername().toLowerCase().contains("cash")));
    }

    @Test
    void csvExportIsAdminOnlyAndHasNoPasswords() throws Exception {
        String secret = "SecretHash" + UUID.randomUUID();
        String name = "Csv" + UUID.randomUUID().toString().substring(0, 8);
        employeeRepository.saveAndFlush(new Employee(name, "csv_" + name.toLowerCase(),
                secret, EmployeeRole.AUDITOR, null));
        var response = mvc.perform(get("/employees/export")
                .with(user("admin").roles("ADMIN")).param("q", name))
                .andExpect(status().isOk()).andReturn().getResponse();
        String csv = response.getContentAsString();
        assertTrue(csv.contains(name));
        assertTrue(csv.contains("Full Name"));
        assertFalse(csv.contains(secret));
        assertFalse(csv.contains("Password"));
        mvc.perform(get("/employees/export").with(user("cashier").roles("CASHIER")))
                .andExpect(status().isForbidden());
    }

    @Test
    void independentStallAssignmentsRenderAndExportWithOpenInViewDisabled() throws Exception {
        String token = UUID.randomUUID().toString().substring(0, 8);
        Customer stall = customerRepository.saveAndFlush(
                new Customer("Aljun Stall", "ALJ_" + token, CustomerType.INDEPENDENT_STALL));
        Employee receiver = new Employee("Receiver Aljun", "receiver_" + token,
                "UnusedHash", EmployeeRole.RECEIVER, null);
        receiver.assignIndependentStall(stall);
        Employee later = new Employee("Z Test Receiver", "inactive_" + token,
                "UnusedHash", EmployeeRole.RECEIVER, null);
        later.assignIndependentStall(stall);
        later.deactivate();
        employeeRepository.saveAllAndFlush(List.of(receiver, later));

        try {
            String html = request("0", "50").getResponse().getContentAsString();
            assertTrue(html.contains("Aljun Stall"));
            assertTrue(html.contains("emx-status--active"));
            assertTrue(html.contains("Deactivate Receiver Aljun"));
            assertTrue(html.indexOf("@" + receiver.getUsername()) >= 0);
            assertTrue(html.indexOf("@" + later.getUsername()) > html.indexOf("@" + receiver.getUsername()));
            assertTrue(html.contains("emx-status--inactive"));
            assertTrue(html.contains("Activate Z Test Receiver"));

            for (String query : List.of("", token, "RECEIV")) {
                var admin = user("admin").roles("ADMIN");
                String searchHtml = mvc.perform(get("/employees").with(admin)
                                .param("q", query).param("size", "50"))
                        .andExpect(status().isOk()).andReturn().getResponse().getContentAsString();
                assertTrue(searchHtml.contains("Deactivate Receiver Aljun"));
                assertTrue(searchHtml.contains("Activate Z Test Receiver"));

                String csv = mvc.perform(get("/employees/export").with(admin).param("q", query))
                        .andExpect(status().isOk()).andReturn().getResponse().getContentAsString();
                assertTrue(csv.contains("\"" + receiver.getUsername() + "\",\"RECEIVER\",\"Aljun Stall\",\"ACTIVE\""));
                assertTrue(csv.contains("\"" + later.getUsername() + "\",\"RECEIVER\",\"Aljun Stall\",\"INACTIVE\""));
            }
        } finally {
            employeeRepository.deleteAll(List.of(receiver, later));
            customerRepository.delete(stall);
        }
    }

    @Test
    void cannotDeactivateWithoutCsrf() throws Exception {
        mvc.perform(post("/employees/deactivate")
                .with(user("admin").roles("ADMIN")).param("employeeId", "1"))
                .andExpect(status().isForbidden());
    }
}
