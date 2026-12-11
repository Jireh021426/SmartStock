package com.smartstock.config;

import com.smartstock.security.EmployeePrincipal;
import com.smartstock.security.GoogleEmployeePrincipal;
import com.smartstock.service.EmployeeGoogleLinkService;
import com.smartstock.service.GoogleEmployeeLoginService;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.beans.factory.annotation.Qualifier;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.core.annotation.Order;
import org.springframework.dao.DuplicateKeyException;
import org.springframework.security.config.annotation.web.builders.HttpSecurity;
import org.springframework.security.core.Authentication;
import org.springframework.security.oauth2.client.OAuth2AuthorizedClient;
import org.springframework.security.oauth2.client.oidc.userinfo.OidcUserService;
import org.springframework.security.oauth2.client.registration.ClientRegistration;
import org.springframework.security.oauth2.client.registration.ClientRegistrationRepository;
import org.springframework.security.oauth2.client.registration.InMemoryClientRegistrationRepository;
import org.springframework.security.oauth2.client.web.AuthorizationRequestRepository;
import org.springframework.security.oauth2.client.web.DefaultOAuth2AuthorizationRequestResolver;
import org.springframework.security.oauth2.client.web.OAuth2AuthorizedClientRepository;
import org.springframework.security.oauth2.client.web.OAuth2AuthorizationRequestCustomizers;
import org.springframework.security.oauth2.core.endpoint.OAuth2AuthorizationRequest;
import org.springframework.security.oauth2.core.oidc.user.OidcUser;
import org.springframework.security.web.DefaultRedirectStrategy;
import org.springframework.security.web.SecurityFilterChain;
import org.springframework.security.web.authentication.session.NullAuthenticatedSessionStrategy;
import org.springframework.security.web.context.HttpSessionSecurityContextRepository;
import org.springframework.security.web.context.NullSecurityContextRepository;
import org.springframework.security.web.header.writers.ReferrerPolicyHeaderWriter;

import java.io.IOException;

@Configuration(proxyBeanMethods = false)
public class GoogleLinkOAuth implements AuthorizationRequestRepository<OAuth2AuthorizationRequest> {

    private static final Logger LOGGER = LoggerFactory.getLogger(GoogleLinkOAuth.class);
    private static final String CALLBACK = "/google-link/oauth2/code/google";
    private static final String AUTHORIZATION = GoogleLinkOAuth.class.getName() + ".authorization";
    private static final String INVITATION = GoogleLinkOAuth.class.getName() + ".invitation";
    private static final String LINK_VERSION = GoogleLinkOAuth.class.getName() + ".linkVersion";
    private static final String EMPLOYEE_ID = GoogleLinkOAuth.class.getName() + ".employeeId";

    private final ClientRegistrationRepository registrations;
    private final EmployeeGoogleLinkService links;
    private final HttpSessionSecurityContextRepository employeeSessions = new HttpSessionSecurityContextRepository();
    private final DefaultRedirectStrategy redirects = new DefaultRedirectStrategy();

    public GoogleLinkOAuth(
            @Qualifier("googleClientRegistration") ObjectProvider<ClientRegistrationRepository> registrations,
            EmployeeGoogleLinkService links) {
        var signIn = registrations.getIfAvailable();
        var google = signIn == null ? null : signIn.findByRegistrationId("google");
        this.registrations = google == null ? null : new InMemoryClientRegistrationRepository(
                ClientRegistration.withClientRegistration(google).redirectUri("{baseUrl}" + CALLBACK).build());
        this.links = links;
    }

    public boolean isEnabled() {
        return registrations != null;
    }

    @Bean
    @Order(1)
    SecurityFilterChain googleLinkCallback(HttpSecurity http) throws Exception {
        http.securityMatcher(CALLBACK)
                .authorizeHttpRequests(auth -> auth.anyRequest().denyAll())
                .headers(headers -> headers.referrerPolicy(
                        policy -> policy.policy(ReferrerPolicyHeaderWriter.ReferrerPolicy.NO_REFERRER)))
                .securityContext(context -> context.securityContextRepository(new NullSecurityContextRepository()))
                .sessionManagement(session -> session.sessionAuthenticationStrategy(new NullAuthenticatedSessionStrategy()))
                .requestCache(cache -> cache.disable());
        if (isEnabled()) {
            var oidc = new OidcUserService();
            oidc.setRetrieveUserInfo(request -> false);
            http.oauth2Login(oauth -> oauth
                    .clientRegistrationRepository(registrations)
                    .authorizedClientRepository(new DiscardAuthorizedClientRepository())
                    .loginPage("/google-link")
                    .authorizationEndpoint(endpoint -> endpoint.authorizationRequestRepository(this))
                    .redirectionEndpoint(endpoint -> endpoint.baseUri(CALLBACK))
                    .userInfoEndpoint(endpoint -> endpoint.oidcUserService(request -> {
                        GoogleEmployeeLoginService.verifiedSubject(request.getIdToken());
                        return oidc.loadUser(request);
                    }))
                    .successHandler(this::complete)
                    .failureHandler((request, response, failure) -> fail(request, response)));
        }
        return http.build();
    }

    public void start(HttpServletRequest request, HttpServletResponse response,
                      EmployeePrincipal employee, String invitationCode) throws IOException {
        start(request, response, employee, links.prepare(employee, invitationCode), null);
    }

    public void startAccountLink(HttpServletRequest request, HttpServletResponse response,
                                 EmployeePrincipal employee, long linkVersion) throws IOException {
        start(request, response, employee, null, linkVersion);
    }

    private void start(HttpServletRequest request, HttpServletResponse response,
                       EmployeePrincipal employee, String hash, Long linkVersion) throws IOException {
        if (!isEnabled()) {
            throw new IllegalArgumentException("Google linking is unavailable.");
        }
        var resolver = new DefaultOAuth2AuthorizationRequestResolver(registrations, "/oauth2/authorization");
        resolver.setAuthorizationRequestCustomizer(builder -> {
            OAuth2AuthorizationRequestCustomizers.withPkce().accept(builder);
            builder.additionalParameters(parameters -> parameters.put("prompt", "select_account"));
        });
        // Redirect using the framework's OIDC state and nonce, with the invitation binding kept server-side.
        var authorization = OAuth2AuthorizationRequest.from(resolver.resolve(request, "google"))
                .attributes(attributes -> {
                    if (linkVersion == null) attributes.put(INVITATION, hash);
                    else attributes.put(LINK_VERSION, linkVersion);
                    attributes.put(EMPLOYEE_ID, employee.getEmployeeId());
                }).build();
        saveAuthorizationRequest(authorization, request, response);
        redirects.sendRedirect(request, response, authorization.getAuthorizationRequestUri());
    }

    public static EmployeePrincipal passwordEmployee(Authentication authentication) {
        if (authentication != null && authentication.isAuthenticated()
                && authentication.getPrincipal() instanceof EmployeePrincipal employee
                && !(employee instanceof GoogleEmployeePrincipal)) {
            return employee;
        }
        return null;
    }

    private void complete(HttpServletRequest request, HttpServletResponse response,
                          Authentication googleAuthentication) throws IOException {
        var authorization = (OAuth2AuthorizationRequest) request.getAttribute(AUTHORIZATION);
        var employee = passwordEmployee(employeeSessions.loadDeferredContext(request).get().getAuthentication());
        if (authorization == null || employee == null
                || !employee.getEmployeeId().equals(authorization.getAttribute(EMPLOYEE_ID))
                || !(googleAuthentication.getPrincipal() instanceof OidcUser google)) {
            fail(request, response);
            return;
        }
        Long linkVersion = authorization.getAttribute(LINK_VERSION);
        try {
            String subject = google.getIdToken().getSubject();
            String email = google.getIdToken().getEmail();
            if (linkVersion == null) {
                links.complete(employee, authorization.getAttribute(INVITATION), subject, email);
            } else {
                links.linkOwnAccount(employee, linkVersion, subject, email);
            }
        } catch (IllegalArgumentException | DuplicateKeyException failure) {
            fail(request, response);
            return;
        }
        redirects.sendRedirect(request, response, linkVersion == null ? "/google-link" : "/account");
    }

    private void fail(HttpServletRequest request, HttpServletResponse response) throws IOException {
        LOGGER.warn("Google account linking failed");
        var authorization = (OAuth2AuthorizationRequest) request.getAttribute(AUTHORIZATION);
        boolean accountLink = authorization != null && authorization.getAttribute(LINK_VERSION) != null;
        redirects.sendRedirect(request, response, accountLink ? "/account?googleError" : "/google-link?error");
    }

    @Override
    public OAuth2AuthorizationRequest loadAuthorizationRequest(HttpServletRequest request) {
        var session = request.getSession(false);
        if (session != null && session.getAttribute(AUTHORIZATION) instanceof OAuth2AuthorizationRequest authorization
                && authorization.getState().equals(request.getParameter("state"))) {
            return authorization;
        }
        return null;
    }

    @Override
    public void saveAuthorizationRequest(OAuth2AuthorizationRequest authorization, HttpServletRequest request,
                                         HttpServletResponse response) {
        if (authorization == null) {
            removeAuthorizationRequest(request, response);
        } else {
            request.getSession().setAttribute(AUTHORIZATION, authorization);
        }
    }

    @Override
    public OAuth2AuthorizationRequest removeAuthorizationRequest(HttpServletRequest request,
                                                               HttpServletResponse response) {
        var authorization = loadAuthorizationRequest(request);
        if (authorization != null) {
            request.getSession(false).removeAttribute(AUTHORIZATION);
            request.setAttribute(AUTHORIZATION, authorization);
        }
        return authorization;
    }

    private static final class DiscardAuthorizedClientRepository implements OAuth2AuthorizedClientRepository {
        @Override
        public <T extends OAuth2AuthorizedClient> T loadAuthorizedClient(
                String id, Authentication principal, HttpServletRequest request) {
            return null;
        }

        @Override
        public void saveAuthorizedClient(OAuth2AuthorizedClient client, Authentication principal,
                                         HttpServletRequest request, HttpServletResponse response) {
        }

        @Override
        public void removeAuthorizedClient(String id, Authentication principal,
                                           HttpServletRequest request, HttpServletResponse response) {
        }
    }
}
