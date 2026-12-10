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
import com.sun.net.httpserver.HttpServer;

import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.AutoConfigureMockMvc;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.context.TestConfiguration;
import org.springframework.context.annotation.Bean;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.mock.web.MockHttpSession;
import org.springframework.security.config.oauth2.client.CommonOAuth2Provider;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.security.oauth2.client.registration.ClientRegistrationRepository;
import org.springframework.security.oauth2.client.registration.InMemoryClientRegistrationRepository;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.web.util.UriComponentsBuilder;
import org.springframework.web.util.UriUtils;

import java.io.IOException;
import java.net.InetSocketAddress;
import java.nio.charset.StandardCharsets;
import java.time.Instant;
import java.util.Date;
import java.util.concurrent.atomic.AtomicReference;

import static org.hamcrest.Matchers.containsString;
import static org.junit.jupiter.api.Assertions.assertNotEquals;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestBuilders.formLogin;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.csrf;
import static org.springframework.security.test.web.servlet.response.SecurityMockMvcResultMatchers.authenticated;
import static org.springframework.security.test.web.servlet.response.SecurityMockMvcResultMatchers.unauthenticated;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.*;

@SpringBootTest(properties = {
        "spring.datasource.url=jdbc:h2:mem:smartstock_test_google;DB_CLOSE_DELAY=-1",
        "SMARTSTOCK_GOOGLE_CLIENT_ID=false"
})
@ActiveProfiles("test")
@AutoConfigureMockMvc
class GoogleLoginIntegrationTest {

    private static final String CLIENT_ID = "smartstock-test";
    private static final AtomicReference<String> TOKEN = new AtomicReference<>();
    private static HttpServer provider;

    @Autowired private MockMvc mvc;
    @Autowired private EmployeeRepository employees;
    @Autowired private JdbcTemplate jdbc;
    @Autowired private PasswordEncoder passwords;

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
        createEmployee("google_disabled", EmployeeRole.CASHIER, "disabled-sub", false);

        mvc.perform(get("/login"))
                .andExpect(status().isOk())
                .andExpect(content().string(containsString("href=\"/oauth2/authorization/google\"")))
                .andExpect(content().string(containsString("name=\"_csrf\"")));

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
        for (String denied : new String[]{"unlinked-sub", "disabled-sub"}) {
            completeLogin(startLogin(), denied, true)
                    .andExpect(redirectedUrl("/login?googleDenied"))
                    .andExpect(unauthenticated());
        }
        completeLogin(startLogin(), "cashier-sub", false)
                .andExpect(redirectedUrl("/login?googleDenied"))
                .andExpect(unauthenticated());

        mvc.perform(get("/login/oauth2/code/google").session(startLogin().session())
                        .param("state", "invalid").param("code", "test-code"))
                .andExpect(redirectedUrl("/login?googleError"))
                .andExpect(unauthenticated());
    }

    private void createEmployee(String username, EmployeeRole role, String subject, boolean active) {
        var employee = new Employee(username, username, passwords.encode("employee-test-password"), role, null);
        if (!active) {
            employee.deactivate();
        }
        employees.saveAndFlush(employee);
        jdbc.update("UPDATE employee SET google_subject = ? WHERE id = ?", subject, employee.getId());
    }

    private LoginRequest startLogin() throws Exception {
        var result = mvc.perform(get("/oauth2/authorization/google")).andExpect(status().isFound()).andReturn();
        var parameters = UriComponentsBuilder.fromUriString(result.getResponse().getRedirectedUrl())
                .build().getQueryParams();
        return new LoginRequest((MockHttpSession) result.getRequest().getSession(false),
                UriUtils.decode(parameters.getFirst("state"), StandardCharsets.UTF_8),
                UriUtils.decode(parameters.getFirst("nonce"), StandardCharsets.UTF_8));
    }

    private org.springframework.test.web.servlet.ResultActions completeLogin(
            LoginRequest login, String subject, boolean verified) throws Exception {
        var now = Instant.now();
        var claims = new JWTClaimsSet.Builder()
                .issuer("https://accounts.google.com")
                .audience(CLIENT_ID)
                .subject(subject)
                .issueTime(Date.from(now))
                .expirationTime(Date.from(now.plusSeconds(120)))
                .claim("nonce", login.nonce())
                .claim("email", "test@example.test")
                .claim("email_verified", verified)
                .build();
        var jwt = new SignedJWT(new JWSHeader.Builder(JWSAlgorithm.RS256)
                .type(JOSEObjectType.JWT).keyID("test-key").build(), claims);
        jwt.sign(Config.signer);
        TOKEN.set(jwt.serialize());

        return mvc.perform(get("/login/oauth2/code/google").session(login.session())
                .param("state", login.state()).param("code", "test-code"));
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
