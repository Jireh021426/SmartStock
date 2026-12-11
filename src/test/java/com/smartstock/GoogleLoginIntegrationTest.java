package com.smartstock;

import com.nimbusds.jose.JOSEObjectType;
import com.nimbusds.jose.JWSAlgorithm;
import com.nimbusds.jose.JWSHeader;
import com.nimbusds.jose.crypto.RSASSASigner;
import com.nimbusds.jose.jwk.JWKSet;
import com.nimbusds.jose.jwk.gen.RSAKeyGenerator;
import com.nimbusds.jwt.JWTClaimsSet;
import com.nimbusds.jwt.SignedJWT;
import com.smartstock.model.Employee;
import com.smartstock.model.EmployeeRole;
import com.smartstock.repository.EmployeeRepository;
import com.smartstock.security.EmployeePrincipal;
import com.smartstock.service.EmployeeGoogleLinkService;
import com.sun.net.httpserver.HttpServer;

import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.AutoConfigureMockMvc;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.context.TestConfiguration;
import org.springframework.boot.test.system.CapturedOutput;
import org.springframework.boot.test.system.OutputCaptureExtension;
import org.springframework.context.annotation.Bean;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.mock.web.MockHttpSession;
import org.springframework.security.config.oauth2.client.CommonOAuth2Provider;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.security.oauth2.client.registration.ClientRegistrationRepository;
import org.springframework.security.oauth2.client.registration.InMemoryClientRegistrationRepository;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.MvcResult;
import org.springframework.test.web.servlet.ResultActions;
import org.springframework.util.MultiValueMap;
import org.springframework.web.util.UriComponentsBuilder;
import org.springframework.web.util.UriUtils;

import java.io.IOException;
import java.net.InetSocketAddress;
import java.net.URI;
import java.nio.charset.StandardCharsets;
import java.time.Instant;
import java.time.OffsetDateTime;
import java.util.Date;
import java.util.List;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicReference;
import java.util.function.Consumer;

import static org.assertj.core.api.Assertions.assertThat;
import static org.hamcrest.Matchers.containsString;
import static org.hamcrest.Matchers.not;
import static org.junit.jupiter.api.Assertions.assertNotEquals;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestBuilders.formLogin;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.csrf;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.user;
import static org.springframework.security.test.web.servlet.response.SecurityMockMvcResultMatchers.authenticated;
import static org.springframework.security.test.web.servlet.response.SecurityMockMvcResultMatchers.unauthenticated;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.*;

@SpringBootTest(properties = {
        "spring.datasource.url=jdbc:h2:mem:smartstock_test_google;DB_CLOSE_DELAY=-1",
        "SMARTSTOCK_GOOGLE_CLIENT_ID=false",
        "server.forward-headers-strategy=framework"
})
@ActiveProfiles("test")
@AutoConfigureMockMvc
@ExtendWith(OutputCaptureExtension.class)
class GoogleLoginIntegrationTest {

    private static final String CLIENT_ID = "smartstock-test";
    private static final String DENIED_MESSAGE = "This Google account isn't registered. Ask your admin to add it.";
    private static final String ERROR_MESSAGE = "be completed. Try again or sign in with your username";
    private static final AtomicReference<String> TOKEN = new AtomicReference<>();
    private static HttpServer provider;

    @Autowired private MockMvc mvc;
    @Autowired private EmployeeRepository employees;
    @Autowired private JdbcTemplate jdbc;
    @Autowired private PasswordEncoder passwords;
    @Autowired private EmployeeGoogleLinkService googleLinks;

    @AfterAll
    static void stopProvider() {
        if (provider != null) {
            provider.stop(0);
        }
    }

    @Test
    void localAndGoogleSignInShareEmployeePermissionsAndSessionRules() throws Exception {
        createEmployee("google_cashier", EmployeeRole.CASHIER, "cashier-sub", true);
        createEmployee("google_receiver", EmployeeRole.RECEIVER, "receiver-sub", true);
        createEmployee("google_manager", EmployeeRole.MANAGER, "manager-sub", true);

        mvc.perform(get("/login"))
                .andExpect(status().isOk())
                .andExpect(content().string(containsString("href=\"/oauth2/authorization/google\"")))
                .andExpect(content().string(containsString("name=\"_csrf\"")))
                .andExpect(content().string(not(containsString(DENIED_MESSAGE))))
                .andExpect(content().string(not(containsString(ERROR_MESSAGE))));

        mvc.perform(formLogin().user("google_cashier").password("employee-test-password"))
                .andExpect(redirectedUrl("/products"))
                .andExpect(authenticated().withUsername("google_cashier"));

        var login = startLogin();
        String originalSessionId = login.session().getId();
        var cashier = (MockHttpSession) completeLogin(login, "cashier-sub", true)
                .andExpect(redirectedUrl("/products"))
                .andExpect(authenticated().withUsername("google_cashier").withRoles("CASHIER"))
                .andReturn().getRequest().getSession(false);
        assertNotEquals(originalSessionId, cashier.getId());
        mvc.perform(get("/dashboard").session(cashier)).andExpect(status().isForbidden());
        mvc.perform(get("/products").session(cashier)).andExpect(status().isOk());
        mvc.perform(post("/logout").session(cashier)).andExpect(status().isForbidden());
        mvc.perform(post("/logout").session(cashier).with(csrf()))
                .andExpect(redirectedUrl("/login?logout"))
                .andExpect(unauthenticated());

        var receiver = (MockHttpSession) completeLogin(startLogin(), "receiver-sub", true)
                .andExpect(redirectedUrl("/transfers"))
                .andExpect(authenticated().withRoles("RECEIVER"))
                .andReturn().getRequest().getSession(false);
        jdbc.update("UPDATE employee SET google_subject = NULL WHERE username = ?", "google_receiver");
        mvc.perform(get("/products").session(receiver)).andExpect(redirectedUrl("/login?sessionExpired"));

        completeLogin(startLogin(), "manager-sub", true)
                .andExpect(redirectedUrl("/dashboard"))
                .andExpect(authenticated().withRoles("MANAGER"));
    }

    @Test
    void unlinkedGoogleAccountSeesAuthorizationMessage() throws Exception {
        expectFailurePage(completeLogin(startLogin(), "unlinked-sub", true),
                "/login?googleDenied", DENIED_MESSAGE, ERROR_MESSAGE);
    }

    @Test
    void inactiveLinkedEmployeeSeesAuthorizationMessage() throws Exception {
        createEmployee("google_disabled", EmployeeRole.CASHIER, "disabled-sub", false);
        expectFailurePage(completeLogin(startLogin(), "disabled-sub", true),
                "/login?googleDenied", DENIED_MESSAGE, ERROR_MESSAGE);
    }

    @Test
    void linkedAccountWithUnverifiedEmailSeesAuthorizationMessage() throws Exception {
        createEmployee("google_unverified", EmployeeRole.CASHIER, "unverified-sub", true);
        expectFailurePage(completeLogin(startLogin(), "unverified-sub", false),
                "/login?googleDenied", DENIED_MESSAGE, ERROR_MESSAGE);
    }

    @Test
    void verifiedApprovedEmailLinksOnceAndThenUsesSubject() throws Exception {
        long id = createEmployee("approved_google", EmployeeRole.MANAGER, null, true);
        googleLinks.approveEmail(id, "  APPROVED-SUB@example.test  ", "admin");

        completeLogin(startLogin(), "approved-sub", true)
                .andExpect(authenticated().withUsername("approved_google").withRoles("MANAGER"));
        var linked = employees.findById(id).orElseThrow();
        assertThat(linked.getGoogleEmail()).isEqualTo("approved-sub@example.test");
        assertThat(linked.getGoogleSubject()).isEqualTo("approved-sub");
        assertThat(linked.getGoogleLinkedAt()).isNotNull();

        completeLogin(startLogin(), "approved-sub", true, "different@example.test")
                .andExpect(authenticated().withUsername("approved_google"));
        expectFailurePage(completeLogin(startLogin(), "another-sub", true, linked.getGoogleEmail()),
                "/login?googleDenied", DENIED_MESSAGE, ERROR_MESSAGE);
    }

    @Test
    void unverifiedAndInactiveApprovalsCannotClaimSubject() throws Exception {
        long unverified = createEmployee("approved_unverified", EmployeeRole.MANAGER, null, true);
        long inactive = createEmployee("approved_inactive", EmployeeRole.MANAGER, null, false);
        googleLinks.approveEmail(unverified, "unverified-approval@example.test", "admin");
        googleLinks.approveEmail(inactive, "inactive-approval@example.test", "admin");

        expectFailurePage(completeLogin(startLogin(), "unverified-approval", false),
                "/login?googleDenied", DENIED_MESSAGE, ERROR_MESSAGE);
        expectFailurePage(completeLogin(startLogin(), "inactive-approval", true),
                "/login?googleDenied", DENIED_MESSAGE, ERROR_MESSAGE);
        assertThat(employees.findById(unverified).orElseThrow().getGoogleSubject()).isNull();
        assertThat(employees.findById(inactive).orElseThrow().getGoogleSubject()).isNull();
    }

    @Test
    void unlinkRequiresPasswordAndAdminCsrf() throws Exception {
        long id = createEmployee("google_only", EmployeeRole.MANAGER, "google-only-sub", true);
        jdbc.update("UPDATE employee SET password_hash = '', google_email = ? WHERE id = ?",
                "google-only-sub@example.test", id);
        var admin = signIn("admin", System.getenv("SMARTSTOCK_ADMIN_PASSWORD"));
        String url = "/employees/" + id + "/google/unlink";
        mvc.perform(post(url).session(admin)).andExpect(status().isForbidden());
        mvc.perform(post(url).with(user("worker").roles("MANAGER")).with(csrf()))
                .andExpect(status().isForbidden());
        mvc.perform(post(url).session(admin).with(csrf()))
                .andExpect(status().is3xxRedirection())
                .andExpect(flash().attribute("error", "Set a password first."));
        assertThat(employees.findById(id).orElseThrow().getGoogleSubject()).isEqualTo("google-only-sub");
    }

    @Test
    void duplicateGoogleEmailIsInlineAndRollsBackCreate() throws Exception {
        long id = createEmployee("email_owner", EmployeeRole.MANAGER, null, true);
        googleLinks.approveEmail(id, "duplicate@example.test", "admin");
        var admin = signIn("admin", System.getenv("SMARTSTOCK_ADMIN_PASSWORD"));
        var result = mvc.perform(post("/employees/create").session(admin).with(csrf())
                        .param("fullName", "Duplicate User").param("username", "duplicate_user")
                        .param("password", "employee-test-password").param("role", "MANAGER")
                        .param("googleEmail", "DUPLICATE@example.test"))
                .andExpect(redirectedUrl("/employees"))
                .andExpect(flash().attribute("createGoogleError", "Google email is already in use."))
                .andReturn();
        mvc.perform(get(result.getResponse().getRedirectedUrl()).session(admin))
                .andExpect(status().isOk())
                .andExpect(content().string(containsString("Google email is already in use.")));
        assertThat(employees.findByUsername("duplicate_user")).isEmpty();
    }

    @Test
    void employeeCanLinkFromAccountWithoutReplacingPasswordSession() throws Exception {
        long id = createEmployee("self_link", EmployeeRole.MANAGER, null, true);
        var session = signIn("self_link", "employee-test-password");
        mvc.perform(get("/account").session(session))
                .andExpect(status().isOk()).andExpect(content().string(containsString("Link Google")));
        mvc.perform(post("/account/google/link").session(session)).andExpect(status().isForbidden());
        var result = mvc.perform(post("/account/google/link").session(session).with(csrf()))
                .andExpect(status().isFound()).andReturn();
        var parameters = UriComponentsBuilder.fromUriString(result.getResponse().getRedirectedUrl())
                .build().getQueryParams();
        completeLink(loginRequest(result, parameters), "self-link-sub", claims -> {})
                .andExpect(redirectedUrl("/account"));
        mvc.perform(get("/account").session(session))
                .andExpect(authenticated().withUsername("self_link").withRoles("MANAGER"))
                .andExpect(content().string(containsString("Google linked")));
        assertThat(employees.findById(id).orElseThrow().getGoogleEmail()).isEqualTo("self-link-sub@example.test");
    }

    @Test
    void callbackWithInvalidStateShowsGenericError() throws Exception {
        var login = startLogin();
        expectFailurePage(mvc.perform(get("/login/oauth2/code/google").session(login.session())
                        .param("state", "invalid").param("code", "test-code")),
                "/login?googleError", ERROR_MESSAGE, DENIED_MESSAGE);
    }

    @Test
    void providerRejectionShowsGenericError(CapturedOutput output) throws Exception {
        var login = startLogin();
        String providerDetail = "synthetic-sensitive-provider-error";
        expectFailurePage(mvc.perform(get("/login/oauth2/code/google").session(login.session())
                        .param("state", login.state()).param("error", "access_denied")
                        .param("error_description", providerDetail)),
                "/login?googleError", ERROR_MESSAGE, DENIED_MESSAGE);
        assertThat(output.getAll()).contains("OAuth callback failed").doesNotContain(providerDetail, login.state());
    }

    @Test
    void forwardedHttpsProducesSeparatePublicCallbacksAndLinkingErrorsKeepSecretsOutOfLogs(CapturedOutput output)
            throws Exception {
        long employeeId = createEmployee("link_proxy", EmployeeRole.CASHIER, null, true);
        var employee = signIn("link_proxy", "employee-test-password");
        String code = invite(signIn("admin", System.getenv("SMARTSTOCK_ADMIN_PASSWORD")), employeeId);
        String publicOrigin = "https://smartstock.dcism.org";
        String forwarded = "host=smartstock.dcism.org;proto=https";

        var signIn = mvc.perform(get("/oauth2/authorization/google").header("Forwarded", forwarded))
                .andExpect(status().isFound()).andReturn();
        assertThat(authorizationParameters(signIn).getFirst("redirect_uri"))
                .isEqualTo(publicOrigin + "/login/oauth2/code/google");
        var startLink = mvc.perform(post("/google-link").session(employee).with(csrf())
                        .param("invitationCode", code).header("Forwarded", forwarded))
                .andExpect(status().isFound()).andReturn();
        var parameters = authorizationParameters(startLink);
        assertThat(parameters.getFirst("redirect_uri")).isEqualTo(publicOrigin + "/google-link/oauth2/code/google");
        var link = loginRequest(startLink, parameters);
        String providerDetail = "synthetic-claim-and-token-detail";
        mvc.perform(get("/google-link/oauth2/code/google").session(employee)
                        .param("state", link.state()).param("error", "access_denied")
                        .param("error_description", providerDetail))
                .andExpect(redirectedUrl("/google-link?error"));
        assertThat(output.getAll()).contains("Google account linking failed")
                .doesNotContain(code, link.state(), link.nonce(), providerDetail);
    }

    @Test
    void simultaneousRedemptionConsumesInvitationAndWritesAuditExactlyOnce() throws Exception {
        long employeeId = createEmployee("link_race", EmployeeRole.CASHIER, null, true);
        var employee = new EmployeePrincipal(employees.findById(employeeId).orElseThrow());
        String hash = googleLinks.prepare(employee, googleLinks.invite(employeeId, "admin"));
        var ready = new CountDownLatch(2);
        var start = new CountDownLatch(1);
        try (var workers = Executors.newFixedThreadPool(2)) {
            var first = workers.submit(() -> redeemAfterBarrier(employee, hash, "race-first", ready, start));
            var second = workers.submit(() -> redeemAfterBarrier(employee, hash, "race-second", ready, start));
            assertThat(ready.await(10, TimeUnit.SECONDS)).isTrue();
            start.countDown();
            assertThat(List.of(first.get(10, TimeUnit.SECONDS), second.get(10, TimeUnit.SECONDS)))
                    .containsExactlyInAnyOrder(true, false);
        }
        assertThat(jdbc.queryForObject("""
                SELECT COUNT(*) FROM employee_google_link_event WHERE employee_id = ? AND action = 'LINKED'
                """, Long.class, employeeId)).isEqualTo(1);
        assertThat(jdbc.queryForObject("SELECT google_invite_hash FROM employee WHERE id = ?", String.class, employeeId))
                .isNull();
    }

    private boolean redeemAfterBarrier(EmployeePrincipal employee, String hash, String subject,
                                       CountDownLatch ready, CountDownLatch start) throws InterruptedException {
        ready.countDown();
        if (!start.await(10, TimeUnit.SECONDS)) {
            throw new IllegalStateException("Concurrent redemption did not start");
        }
        try {
            googleLinks.complete(employee, hash, subject);
            return true;
        } catch (IllegalArgumentException alreadyRedeemed) {
            return false;
        }
    }

    private MultiValueMap<String, String> authorizationParameters(MvcResult result) {
        return UriComponentsBuilder.fromUriString(result.getResponse().getRedirectedUrl()).build().getQueryParams();
    }

    @Test
    void administratorInvitesAndRevokesWithAuditAndOldGoogleSessionsStayRevokedAfterRelinking() throws Exception {
        long employeeId = createEmployee("link_cashier", EmployeeRole.CASHIER, null, true);
        var admin = signIn("admin", System.getenv("SMARTSTOCK_ADMIN_PASSWORD"));
        var employee = signIn("link_cashier", "employee-test-password");
        mvc.perform(get("/employees").session(admin).param("q", "link_cashier"))
                .andExpect(content().string(containsString("Password only")))
                .andExpect(content().string(containsString("Link Google")));

        String code = invite(admin, employeeId);
        assertThat(jdbc.queryForObject("SELECT google_invite_hash FROM employee WHERE id = ?", String.class, employeeId))
                .hasSize(64).isNotEqualTo(code);
        var link = startLink(employee, code);
        assertThat(link.nonce()).isNotBlank();
        mvc.perform(get("/google-link/oauth2/code/google").session(employee)
                        .param("state", "wrong-state").param("code", "link-test-code"))
                .andExpect(redirectedUrl("/google-link?error"));
        var secondSession = signIn("link_cashier", "employee-test-password");
        var secondClaim = startLink(secondSession, code);
        completeLink(link, "link-cashier-sub", claims -> {})
                .andExpect(redirectedUrl("/google-link"));
        mvc.perform(get("/google-link").session(employee))
                .andExpect(status().isOk()).andExpect(content().string(containsString("Your Google account is linked.")));
        completeLink(secondClaim, "second-browser-sub", claims -> {})
                .andExpect(redirectedUrl("/google-link?error"));
        mvc.perform(get("/products").session(employee))
                .andExpect(authenticated().withUsername("link_cashier").withRoles("CASHIER"));
        mvc.perform(get("/employees").session(admin).param("q", "link_cashier"))
                .andExpect(content().string(containsString("Unlink Google")));
        startLinkRequest(employee, code).andExpect(redirectedUrl("/google-link?error"));

        var google = (MockHttpSession) completeLogin(startLogin(), "link-cashier-sub", true)
                .andExpect(authenticated().withUsername("link_cashier").withRoles("CASHIER"))
                .andReturn().getRequest().getSession(false);
        mvc.perform(post("/employees/" + employeeId + "/google/unlink").session(admin).with(csrf()))
                .andExpect(status().is3xxRedirection()).andExpect(flash().attributeExists("notice"));
        var unlinked = employees.findById(employeeId).orElseThrow();
        assertThat(unlinked.getGoogleEmail()).isNull();
        assertThat(unlinked.getGoogleSubject()).isNull();
        assertThat(unlinked.getGoogleLinkedAt()).isNull();
        completeLink(startLink(employee, invite(admin, employeeId)), "link-cashier-sub", claims -> {})
                .andExpect(redirectedUrl("/google-link"));
        mvc.perform(get("/products").session(google)).andExpect(redirectedUrl("/login?sessionExpired"));
        mvc.perform(get("/products").session(employee)).andExpect(status().isOk());
        assertThat(jdbc.queryForList("""
                SELECT action FROM employee_google_link_event WHERE employee_id = ? ORDER BY id
                """, String.class, employeeId)).containsExactly("INVITED", "LINKED", "UNLINKED", "INVITED", "LINKED");
        assertThat(jdbc.queryForList("""
                SELECT actor FROM employee_google_link_event WHERE employee_id = ? ORDER BY id
                """, String.class, employeeId)).containsExactly("admin", "link_cashier", "admin", "admin", "link_cashier");
        assertThat(jdbc.queryForList("""
                SELECT authorized_by FROM employee_google_link_event WHERE employee_id = ? AND action = 'LINKED'
                """, String.class, employeeId)).containsOnly("admin");
    }

    @Test
    void linkingRequiresAdministratorCsrfAndTheInvitedPasswordAccount() throws Exception {
        long employeeId = createEmployee("link_intended", EmployeeRole.CASHIER, null, true);
        long inactiveId = createEmployee("link_inactive", EmployeeRole.CASHIER, null, false);
        createEmployee("link_other", EmployeeRole.CASHIER, null, true);
        var admin = signIn("admin", System.getenv("SMARTSTOCK_ADMIN_PASSWORD"));
        var other = signIn("link_other", "employee-test-password");
        for (String action : new String[]{"invite", "revoke"}) {
            mvc.perform(post("/employees/google-link/" + action).session(admin)
                            .param("employeeId", String.valueOf(employeeId)))
                    .andExpect(status().isForbidden());
            mvc.perform(post("/employees/google-link/" + action).session(other).with(csrf())
                            .param("employeeId", String.valueOf(employeeId)))
                    .andExpect(status().isForbidden());
        }
        mvc.perform(post("/employees/google-link/invite").session(admin).with(csrf())
                        .param("employeeId", String.valueOf(inactiveId)))
                .andExpect(flash().attributeExists("error"));
        String code = invite(admin, employeeId);
        startLinkRequest(other, code).andExpect(redirectedUrl("/google-link?error"));
        mvc.perform(post("/google-link").session(other).param("invitationCode", code))
                .andExpect(status().isForbidden());
        var employee = signIn("link_intended", "employee-test-password");
        var pending = startLink(employee, code);
        revoke(admin, employeeId);
        completeLink(pending, "cancelled-sub", claims -> {}).andExpect(redirectedUrl("/google-link?error"));
        assertThat(jdbc.queryForObject("SELECT google_subject FROM employee WHERE id = ?", String.class, employeeId))
                .isNull();
    }

    @Test
    void linkingRejectsExpiredReplacedAndInactiveInvitationsAtCallback() throws Exception {
        long employeeId = createEmployee("link_expiring", EmployeeRole.CASHIER, null, true);
        var admin = signIn("admin", System.getenv("SMARTSTOCK_ADMIN_PASSWORD"));
        var employee = signIn("link_expiring", "employee-test-password");
        var stale = startLink(employee, invite(admin, employeeId));
        String currentCode = invite(admin, employeeId);
        completeLink(stale, "replaced-sub", claims -> {}).andExpect(redirectedUrl("/google-link?error"));
        var expires = startLink(employee, currentCode);
        jdbc.update("UPDATE employee SET google_invite_expires_at = ? WHERE id = ?",
                OffsetDateTime.now().minusMinutes(1), employeeId);
        completeLink(expires, "expired-sub", claims -> {}).andExpect(redirectedUrl("/google-link?error"));
        var deactivate = startLink(employee, invite(admin, employeeId));
        mvc.perform(post("/employees/deactivate").session(admin).with(csrf())
                        .param("employeeId", String.valueOf(employeeId)))
                .andExpect(flash().attributeExists("notice"));
        completeLink(deactivate, "inactive-sub", claims -> {}).andExpect(redirectedUrl("/google-link?error"));
        assertThat(jdbc.queryForObject("SELECT google_invite_hash FROM employee WHERE id = ?", String.class, employeeId))
                .isNull();
    }

    @Test
    void linkingRejectsDuplicateSubjectsAndInvalidGoogleClaims() throws Exception {
        long employeeId = createEmployee("link_claims", EmployeeRole.CASHIER, null, true);
        createEmployee("link_existing", EmployeeRole.CASHIER, "existing-linked-sub", false);
        var employee = signIn("link_claims", "employee-test-password");
        String code = invite(signIn("admin", System.getenv("SMARTSTOCK_ADMIN_PASSWORD")), employeeId);
        for (Consumer<JWTClaimsSet.Builder> alter : List.<Consumer<JWTClaimsSet.Builder>>of(
                claims -> claims.issuer("https://issuer.invalid"),
                claims -> claims.audience("wrong-client"),
                claims -> claims.expirationTime(Date.from(Instant.now().minusSeconds(300))),
                claims -> claims.claim("email_verified", false),
                claims -> claims.subject(""),
                claims -> claims.claim("nonce", "wrong-nonce"))) {
            completeLink(startLink(employee, code), "claims-sub", alter)
                    .andExpect(redirectedUrl("/google-link?error"));
        }
        completeLink(startLink(employee, code), "existing-linked-sub", claims -> {})
                .andExpect(redirectedUrl("/google-link?error"));
        assertThat(jdbc.queryForObject("SELECT google_subject FROM employee WHERE id = ?", String.class, employeeId))
                .isNull();
        assertThat(jdbc.queryForObject("""
                SELECT COUNT(*) FROM employee_google_link_event WHERE employee_id = ? AND action = 'LINKED'
                """, Long.class, employeeId)).isZero();
        completeLink(startLink(employee, code), "claims-sub", claims -> {})
                .andExpect(redirectedUrl("/google-link"));
    }

    private MockHttpSession signIn(String username, String password) throws Exception {
        return (MockHttpSession) mvc.perform(formLogin().user(username).password(password))
                .andExpect(authenticated().withUsername(username)).andReturn().getRequest().getSession(false);
    }

    private String invite(MockHttpSession admin, long employeeId) throws Exception {
        var result = mvc.perform(post("/employees/google-link/invite").session(admin).with(csrf())
                        .param("employeeId", String.valueOf(employeeId)).param("q", "employee name + role"))
                .andExpect(status().is3xxRedirection()).andExpect(flash().attributeExists("googleInvitationCode"))
                .andReturn();
        String code = (String) result.getFlashMap().get("googleInvitationCode");
        String location = result.getResponse().getRedirectedUrl();
        assertThat(location).doesNotContain(code);
        mvc.perform(get(URI.create(location)).session(admin))
                .andExpect(header().string("Cache-Control", containsString("no-store")))
                .andExpect(content().string(containsString(code)));
        mvc.perform(get(URI.create(location)).session(admin)).andExpect(content().string(not(containsString(code))));
        return code;
    }

    private void revoke(MockHttpSession admin, long employeeId) throws Exception {
        mvc.perform(post("/employees/google-link/revoke").session(admin).with(csrf())
                        .param("employeeId", String.valueOf(employeeId)))
                .andExpect(status().is3xxRedirection()).andExpect(flash().attributeExists("notice"));
    }

    private ResultActions startLinkRequest(MockHttpSession session, String code) throws Exception {
        return mvc.perform(post("/google-link").session(session).with(csrf()).param("invitationCode", code));
    }

    private LoginRequest startLink(MockHttpSession session, String code) throws Exception {
        var result = startLinkRequest(session, code).andExpect(status().isFound()).andReturn();
        var parameters = UriComponentsBuilder.fromUriString(result.getResponse().getRedirectedUrl())
                .build().getQueryParams();
        assertThat(UriUtils.decode(parameters.getFirst("redirect_uri"), StandardCharsets.UTF_8))
                .isEqualTo("http://localhost/google-link/oauth2/code/google");
        assertThat(parameters.getFirst("code_challenge_method")).isEqualTo("S256");
        assertThat(parameters.getFirst("code_challenge")).isNotBlank();
        assertThat(result.getResponse().getRedirectedUrl()).doesNotContain(code);
        return loginRequest(result, parameters);
    }

    private ResultActions completeLink(LoginRequest login, String subject,
                                       Consumer<JWTClaimsSet.Builder> alter) throws Exception {
        setToken(login, subject, true, alter);
        return mvc.perform(get("/google-link/oauth2/code/google").session(login.session())
                .param("state", login.state()).param("code", "link-test-code"));
    }

    private void expectFailurePage(ResultActions callback, String location,
                                   String expectedMessage, String otherMessage) throws Exception {
        var result = callback.andExpect(redirectedUrl(location))
                .andExpect(unauthenticated())
                .andReturn();
        mvc.perform(get(result.getResponse().getRedirectedUrl())
                        .session((MockHttpSession) result.getRequest().getSession(false)))
                .andExpect(status().isOk())
                .andExpect(unauthenticated())
                .andExpect(content().string(containsString(expectedMessage)))
                .andExpect(content().string(not(containsString(otherMessage))));
    }

    private long createEmployee(String username, EmployeeRole role, String subject, boolean active) {
        var employee = new Employee(username, username, passwords.encode("employee-test-password"), role, null);
        if (!active) {
            employee.deactivate();
        }
        employees.saveAndFlush(employee);
        jdbc.update("UPDATE employee SET google_subject = ? WHERE id = ?", subject, employee.getId());
        return employee.getId();
    }

    private LoginRequest startLogin() throws Exception {
        var result = mvc.perform(get("/oauth2/authorization/google")).andExpect(status().isFound()).andReturn();
        var parameters = UriComponentsBuilder.fromUriString(result.getResponse().getRedirectedUrl())
                .build().getQueryParams();
        return loginRequest(result, parameters);
    }

    private LoginRequest loginRequest(MvcResult result, MultiValueMap<String, String> parameters) {
        return new LoginRequest((MockHttpSession) result.getRequest().getSession(false),
                UriUtils.decode(parameters.getFirst("state"), StandardCharsets.UTF_8),
                UriUtils.decode(parameters.getFirst("nonce"), StandardCharsets.UTF_8));
    }

    private ResultActions completeLogin(
            LoginRequest login, String subject, boolean verified) throws Exception {
        return completeLogin(login, subject, verified, subject + "@example.test");
    }

    private ResultActions completeLogin(LoginRequest login, String subject, boolean verified, String email) throws Exception {
        setToken(login, subject, verified, claims -> claims.claim("email", email));
        return mvc.perform(get("/login/oauth2/code/google").session(login.session())
                .param("state", login.state()).param("code", "test-code"));
    }

    private void setToken(LoginRequest login, String subject, boolean verified,
                          Consumer<JWTClaimsSet.Builder> alter) throws Exception {
        var now = Instant.now();
        var claims = new JWTClaimsSet.Builder()
                .issuer("https://accounts.google.com")
                .audience(CLIENT_ID)
                .subject(subject)
                .issueTime(Date.from(now))
                .expirationTime(Date.from(now.plusSeconds(120)))
                .claim("nonce", login.nonce())
                .claim("email", subject + "@example.test")
                .claim("email_verified", verified);
        alter.accept(claims);
        var jwt = new SignedJWT(new JWSHeader.Builder(JWSAlgorithm.RS256)
                .type(JOSEObjectType.JWT).keyID("test-key").build(), claims.build());
        jwt.sign(Config.signer);
        TOKEN.set(jwt.serialize());
    }

    private record LoginRequest(MockHttpSession session, String state, String nonce) {}

    @TestConfiguration
    static class Config {
        private static RSASSASigner signer;

        @Bean
        ClientRegistrationRepository googleClientRegistration() throws Exception {
            var key = new RSAKeyGenerator(2048).keyID("test-key").generate();
            signer = new RSASSASigner(key);
            provider = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
            provider.createContext("/keys", exchange ->
                    respond(exchange, new JWKSet(key.toPublicJWK()).toString()));
            provider.createContext("/token", exchange -> respond(exchange,
                    """
                    {"access_token":"test-token","token_type":"Bearer","expires_in":120,"id_token":"%s"}
                    """.formatted(TOKEN.get())));
            provider.start();
            String base = "http://127.0.0.1:" + provider.getAddress().getPort();
            return new InMemoryClientRegistrationRepository(CommonOAuth2Provider.GOOGLE.getBuilder("google")
                    .clientId(CLIENT_ID)
                    .clientSecret("test-only")
                    .issuerUri("https://accounts.google.com")
                    .scope("openid", "email")
                    .tokenUri(base + "/token")
                    .jwkSetUri(base + "/keys")
                    .build());
        }

        private static void respond(com.sun.net.httpserver.HttpExchange exchange, String json) throws IOException {
            byte[] bytes = json.getBytes(StandardCharsets.UTF_8);
            try (exchange) {
                exchange.getResponseHeaders().set("Content-Type", "application/json");
                exchange.sendResponseHeaders(200, bytes.length);
                exchange.getResponseBody().write(bytes);
            }
        }
    }
}
