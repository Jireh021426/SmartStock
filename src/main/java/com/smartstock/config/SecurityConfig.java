
package com.smartstock.config;

import org.springframework.security.web.access.intercept.AuthorizationFilter;

import com.smartstock.repository.EmployeeRepository;
import com.smartstock.service.EmployeeUserDetailsService;
import com.smartstock.service.GoogleEmployeeLoginService;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.beans.factory.annotation.Qualifier;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;

import org.springframework.http.HttpMethod;

import org.springframework.security.authentication.AuthenticationManager;
import org.springframework.security.authentication.ProviderManager;
import org.springframework.security.authentication.dao.DaoAuthenticationProvider;

import org.springframework.security.config.annotation.web.builders.HttpSecurity;
import org.springframework.security.config.annotation.authentication.builders.AuthenticationManagerBuilder;

import org.springframework.security.core.userdetails.User;
import org.springframework.security.core.userdetails.UserDetails;
import org.springframework.security.core.userdetails.UserDetailsService;

import org.springframework.security.crypto.bcrypt.BCryptPasswordEncoder;
import org.springframework.security.crypto.password.PasswordEncoder;

import org.springframework.security.provisioning.InMemoryUserDetailsManager;
import org.springframework.security.config.oauth2.client.CommonOAuth2Provider;
import org.springframework.security.oauth2.client.registration.ClientRegistrationRepository;
import org.springframework.security.oauth2.client.registration.InMemoryClientRegistrationRepository;
import org.springframework.security.oauth2.client.web.HttpSessionOAuth2AuthorizedClientRepository;
import org.springframework.security.oauth2.core.OAuth2AuthenticationException;
import org.springframework.security.web.DefaultRedirectStrategy;
import org.springframework.security.web.SecurityFilterChain;
import org.springframework.security.web.authentication.AuthenticationSuccessHandler;

import java.util.List;

@Configuration
public class SecurityConfig {

    private static final Logger LOGGER = LoggerFactory.getLogger(SecurityConfig.class);

    @Bean
    @ConditionalOnProperty(name = {"SMARTSTOCK_GOOGLE_CLIENT_ID", "SMARTSTOCK_GOOGLE_CLIENT_SECRET"})
    public ClientRegistrationRepository googleClientRegistration(
            @Value("${SMARTSTOCK_GOOGLE_CLIENT_ID}") String clientId,
            @Value("${SMARTSTOCK_GOOGLE_CLIENT_SECRET}") String clientSecret) {
        var registration = CommonOAuth2Provider.GOOGLE.getBuilder("google")
                .clientId(clientId)
                .clientSecret(clientSecret)
                .issuerUri("https://accounts.google.com")
                .scope("openid", "email")
                .build();
        return new InMemoryClientRegistrationRepository(registration);
    }

    @Bean
    public PasswordEncoder passwordEncoder() {
        return new BCryptPasswordEncoder();
    }

    @Bean
    public UserDetailsService temporaryAdminService(
            PasswordEncoder encoder) {

        String password =
                System.getenv("SMARTSTOCK_ADMIN_PASSWORD");

        if (password == null || password.isBlank()) {
            throw new IllegalStateException(
                    "SMARTSTOCK_ADMIN_PASSWORD is required.");
        }

        UserDetails admin = User.builder()
                .username("admin")
                .password(encoder.encode(password))
                .roles("ADMIN")
                .build();

        return new InMemoryUserDetailsManager(admin);
    }

    @Bean
    public AuthenticationManager authenticationManager(
            EmployeeUserDetailsService employeeService,
            @Qualifier("temporaryAdminService")
            UserDetailsService temporaryAdminService,
            PasswordEncoder encoder) {

        DaoAuthenticationProvider employeeProvider =
                new DaoAuthenticationProvider();

        employeeProvider.setUserDetailsService(employeeService);
        employeeProvider.setPasswordEncoder(encoder);

        DaoAuthenticationProvider adminProvider =
                new DaoAuthenticationProvider();

        adminProvider.setUserDetailsService(
                temporaryAdminService);
        adminProvider.setPasswordEncoder(encoder);

        return new ProviderManager(
                List.of(employeeProvider, adminProvider));
    }

    @Bean
    public SecurityFilterChain securityFilterChain(
            HttpSecurity http,
            AuthenticationManager authenticationManager,
            EmployeeRepository employeeRepository,
            @Qualifier("googleClientRegistration") ObjectProvider<ClientRegistrationRepository> registrations,
            GoogleEmployeeLoginService googleLogin,
            com.smartstock.service.SecurityActivityService activity)
            throws Exception {

        http.getSharedObject(AuthenticationManagerBuilder.class)
                .parentAuthenticationManager(authenticationManager);

        http.addFilterBefore(
                    new EmployeeSessionValidationFilter(employeeRepository),
                    AuthorizationFilter.class
            )

            .authorizeHttpRequests(auth -> auth

                .requestMatchers(HttpMethod.GET, "/login").permitAll()
                .requestMatchers("/mobile-demo.html").hasRole("ADMIN")

                .requestMatchers(HttpMethod.GET, "/google-link").authenticated()
                .requestMatchers(HttpMethod.POST, "/google-link", "/account/google/link").authenticated()
                .requestMatchers(HttpMethod.GET, "/account").authenticated()

                // Public static resources and error handling
                .requestMatchers(
                        "/css/**",
                        "/js/**",
                        "/images/**",
                        "/favicon.ico",
                        "/error"
                ).permitAll()

                // Financial dashboard
                .requestMatchers(
                        HttpMethod.GET,
                        "/",
                        "/dashboard",
                        "/dashboard/export"
                ).hasAnyRole("ADMIN", "MANAGER")

                // General home and product catalog
                .requestMatchers(
                        HttpMethod.GET,
                        "/home",
                        "/products"
                ).authenticated()

                // Employee administration
                .requestMatchers(
                        "/employees",
                        "/employees/**"
                ).hasRole("ADMIN")

                // Supplier administration
                // Only administrators can access and modify suppliers
                .requestMatchers(
                        "/suppliers",
                        "/suppliers/**"
                ).hasRole("ADMIN")

                // Product administration
                .requestMatchers(
                        HttpMethod.GET,
                        "/products/new",
                        "/products/*/edit"
                ).hasRole("ADMIN")

                .requestMatchers(
                        HttpMethod.POST,
                        "/products/save",
                        "/products/*/save",
                        "/products/*/delete"
                ).hasRole("ADMIN")

                .requestMatchers("/products/**").denyAll()

                // Location visibility
                .requestMatchers(
                        HttpMethod.GET,
                        "/locations",
                        "/locations/",
                        "/locations/*/balance-history"
                ).hasAnyRole(
                        "ADMIN", "MANAGER", "AUDITOR"
                )

                // Location management
                .requestMatchers("/locations/**")
                .hasRole("ADMIN")

                // Inventory history
                .requestMatchers(
                        HttpMethod.GET,
                        "/inventory",
                        "/inventory/"
                ).hasAnyRole(
                        "ADMIN",
                        "MANAGER",
                        "AUDITOR",
                        "SENDER",
                        "RECEIVER"
                )

                // Manual inventory adjustments
                .requestMatchers(
                        HttpMethod.GET,
                        "/inventory/new",
                        "/inventory/stock-in",
                        "/inventory/distribution",
                        "/inventory/remaining",
                        "/inventory/purchase-suggestion",
                        "/inventory/location-stock"
                ).hasRole("ADMIN")

                .requestMatchers(
                        HttpMethod.POST,
                        "/inventory/save",
                        "/inventory/batch-delivery"
                ).hasRole("ADMIN")

                .requestMatchers("/inventory/**").denyAll()

                // Stock transfers
                .requestMatchers(
                        HttpMethod.POST,
                        "/transfers/dispatch"
                ).hasRole("SENDER")

                .requestMatchers(
                        HttpMethod.POST,
                        "/transfers/receive",
                        "/transfers/receive-credit"
                ).hasRole("RECEIVER")

                .requestMatchers(
                        HttpMethod.POST,
                        "/transfers/resolve"
                ).hasAnyRole("ADMIN", "MANAGER")

                .requestMatchers(
                        HttpMethod.GET,
                        "/transfers",
                        "/transfers/"
                ).hasAnyRole(
                        "ADMIN",
                        "MANAGER",
                        "SENDER",
                        "RECEIVER",
                        "AUDITOR"
                )

                .requestMatchers("/transfers/**").denyAll()

                // Physical stock audits
                .requestMatchers(
                        HttpMethod.GET,
                        "/audits",
                        "/audits/"
                ).hasAnyRole(
                        "ADMIN",
                        "MANAGER",
                        "AUDITOR"
                )

                .requestMatchers(
                        HttpMethod.POST,
                        "/audits/count", "/audits/batch-count"
                ).hasRole("AUDITOR")

                .requestMatchers(
                        HttpMethod.POST,
                        "/audits/review", "/audits/batch-review"
                ).hasAnyRole("ADMIN", "MANAGER")

                .requestMatchers("/audits/**").denyAll()
                .requestMatchers(HttpMethod.POST, "/inventory-loss/review").hasAnyRole("ADMIN", "MANAGER")
                .requestMatchers(HttpMethod.GET, "/inventory-loss").hasAnyRole("ADMIN", "MANAGER", "AUDITOR")
                .requestMatchers(HttpMethod.POST, "/inventory-loss/submit").hasAnyRole("ADMIN", "MANAGER", "AUDITOR")
                .requestMatchers("/inventory-loss/**").denyAll()
                .requestMatchers(HttpMethod.GET, "/notifications").authenticated()
                .requestMatchers(HttpMethod.POST, "/notifications/event", "/notifications/read").authenticated()
                .requestMatchers("/notifications/**").denyAll()
                .requestMatchers("/supplier-payables", "/supplier-payables/**", "/finance", "/finance/**", "/stock-lots", "/stock-lots/**")
                    .hasAnyRole("ADMIN", "MANAGER")

                // Daily closing counts, history and independent review
                .requestMatchers(HttpMethod.GET, "/daily-closing", "/daily-closing/")
                .hasAnyRole("ADMIN", "MANAGER", "AUDITOR")
                .requestMatchers(HttpMethod.POST, "/daily-closing/count")
                .hasAnyRole("ADMIN", "MANAGER", "AUDITOR")
                .requestMatchers(HttpMethod.POST, "/daily-closing/review", "/daily-closing/reopen")
                .hasAnyRole("ADMIN", "MANAGER")
                .requestMatchers("/daily-closing/**").denyAll()

                // Historical source evidence; never modifies live inventory or sales.
                .requestMatchers(HttpMethod.GET, "/historical-reconciliation", "/historical-reconciliation/*")
                .hasAnyRole("ADMIN", "MANAGER", "AUDITOR")
                .requestMatchers(HttpMethod.POST, "/historical-reconciliation", "/historical-reconciliation/**")
                .hasAnyRole("ADMIN", "MANAGER")
                .requestMatchers("/historical-reconciliation/**").denyAll()

                // Sales: read-only access for auditors
                .requestMatchers(
                        HttpMethod.GET,
                        "/sales"
                ).hasAnyRole(
                        "ADMIN",
                        "MANAGER",
                        "CASHIER",
                        "AUDITOR"
                )

                // Administrators can record sales on behalf of an active
                // stall cashier; remittance ownership stays with that cashier.
                .requestMatchers(
                        HttpMethod.GET,
                        "/sales/new"
                ).hasAnyRole("ADMIN", "CASHIER")

                .requestMatchers(
                        HttpMethod.POST,
                        "/sales/save"
                ).hasAnyRole("ADMIN", "CASHIER")

                // Individual receipts
                .requestMatchers(
                        HttpMethod.GET,
                        "/sales/*"
                ).hasAnyRole(
                        "ADMIN",
                        "MANAGER",
                        "CASHIER",
                        "AUDITOR"
                )

                .requestMatchers("/sales/**").denyAll()

                // Independent stall deliveries and collections are company-managed.
                // Cashiers cannot mutate these accounts or bypass remittance rules.
                .requestMatchers("/own-stalls", "/other-stalls", "/independent-stalls", "/independent-stalls/**")
                .hasAnyRole("ADMIN", "MANAGER")

                // Customer and credit information
                .requestMatchers(
                        HttpMethod.GET,
                        "/customers"
                ).hasAnyRole(
                        "ADMIN",
                        "MANAGER",
                        "CASHIER",
                        "AUDITOR"
                )

                // Customer creation
                .requestMatchers(
                        HttpMethod.GET,
                        "/customers/new"
                ).hasRole("CASHIER")

                .requestMatchers(
                        HttpMethod.POST,
                        "/customers/save"
                ).hasRole("CASHIER")

                .requestMatchers("/customers/**").denyAll()

                // Customer credit repayments
                .requestMatchers(
                        HttpMethod.GET,
                        "/payments/new"
                ).hasRole("CASHIER")

                .requestMatchers(
                        HttpMethod.POST,
                        "/payments/save"
                ).hasRole("CASHIER")

                .requestMatchers("/payments/**").denyAll()

                // Remittance viewing
                .requestMatchers(
                        HttpMethod.GET,
                        "/remittances", "/remittances/history"
                ).access((user, context) -> remittanceAccess(user.get(), employeeRepository, true))

                // Cashier submits own remittance
                .requestMatchers(
                        HttpMethod.POST,
                        "/remittances/submit"
                ).hasRole("CASHIER")

                // Management verifies remittances
                .requestMatchers(
                        HttpMethod.POST,
                        "/remittances/verify"
                ).access((user, context) -> remittanceAccess(user.get(), employeeRepository, false))

                .requestMatchers("/remittances/**").denyAll()

                // Expenses
                .requestMatchers(
                        HttpMethod.POST,
                        "/expenses"
                ).hasAnyRole("ADMIN", "MANAGER")

                // Explicit default-deny policy
                .anyRequest().denyAll()
            )

            .exceptionHandling(errors -> errors.accessDeniedHandler((request, response, denied) -> {
                String path = request.getServletPath();
                if ("POST".equals(request.getMethod()) && java.util.Set.of(
                        "/inventory-loss/review", "/inventory-loss/submit", "/inventory/save",
                        "/inventory/batch-delivery", "/audits/review", "/audits/batch-review",
                        "/daily-closing/reopen", "/finance/allocate", "/supplier-payables/settle").contains(path)) {
                    var authentication = org.springframework.security.core.context.SecurityContextHolder
                            .getContext().getAuthentication();
                    if (authentication != null && authentication.isAuthenticated()
                            && !(authentication instanceof org.springframework.security.authentication.AnonymousAuthenticationToken)) {
                        activity.record("ADJUSTMENT_DENIED", authentication.getName(), path);
                    }
                }
                response.sendError(403);
            }))
            .formLogin(form -> form
                .loginPage("/login")
                .successHandler(employeeLanding(activity, "password"))
                .failureHandler((request, response, failure) -> {
                    activity.record("LOGIN_FAILED", "anonymous", "password");
                    new DefaultRedirectStrategy().sendRedirect(request, response, "/login?error");
                })
                .permitAll()
            )

            .logout(logout -> logout
                    .logoutSuccessUrl("/login?logout")
                    .permitAll()
            );

        var clients = registrations.getIfAvailable();
        if (clients != null) {
            var redirectStrategy = new DefaultRedirectStrategy();
            http.oauth2Login(oauth -> oauth
                    .clientRegistrationRepository(clients)
                    .authorizedClientRepository(new HttpSessionOAuth2AuthorizedClientRepository())
                    .loginPage("/login")
                    .userInfoEndpoint(userInfo -> userInfo.oidcUserService(googleLogin))
                    .successHandler(employeeLanding(activity, "google"))
                    .failureHandler((request, response, failure) -> {
                        boolean denied = failure instanceof OAuth2AuthenticationException oauthFailure
                                && "google_account_not_authorized".equals(oauthFailure.getError().getErrorCode());
                        activity.record("LOGIN_FAILED", "anonymous", "google");
                        LOGGER.warn("Google sign-in failed: {}",
                                denied ? "employee authorization denied" : "OAuth callback failed");
                        redirectStrategy.sendRedirect(request, response,
                                denied ? "/login?googleDenied" : "/login?googleError");
                    })
                    .permitAll());
        }

        return http.build();
    }

    private org.springframework.security.authorization.AuthorizationDecision remittanceAccess(
            org.springframework.security.core.Authentication auth, EmployeeRepository employees, boolean allowCashier) {
        boolean privileged = auth.getAuthorities().stream().anyMatch(a ->
                a.getAuthority().equals("ROLE_ADMIN") || a.getAuthority().equals("ROLE_MANAGER")
                        || (allowCashier && a.getAuthority().equals("ROLE_CASHIER")));
        boolean auditor = auth.getAuthorities().stream().anyMatch(a -> a.getAuthority().equals("ROLE_AUDITOR"));
        return new org.springframework.security.authorization.AuthorizationDecision(privileged || (auditor
                && employees.findByUsername(auth.getName().toLowerCase(java.util.Locale.ROOT))
                        .filter(com.smartstock.model.Employee::isRemittanceReviewer).isPresent()));
    }

    private AuthenticationSuccessHandler employeeLanding(
            com.smartstock.service.SecurityActivityService activity, String method) {
        return (request, response, authentication) -> {
            activity.record("LOGIN_SUCCEEDED", authentication.getName(), method);
            var roles = authentication.getAuthorities().stream()
                    .map(authority -> authority.getAuthority())
                    .toList();
            String destination = "/products";
            if (roles.contains("ROLE_RECEIVER")) {
                destination = "/transfers";
            } else if (roles.contains("ROLE_ADMIN") || roles.contains("ROLE_MANAGER")) {
                destination = "/dashboard";
            }
            response.sendRedirect(request.getContextPath() + destination);
        };
    }
}
