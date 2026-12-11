package com.smartstock.service;

import com.smartstock.repository.EmployeeRepository;
import com.smartstock.security.GoogleEmployeePrincipal;
import org.springframework.security.oauth2.client.oidc.userinfo.OidcUserRequest;
import org.springframework.security.oauth2.client.oidc.userinfo.OidcUserService;
import org.springframework.security.oauth2.client.userinfo.OAuth2UserService;
import org.springframework.security.oauth2.core.OAuth2AuthenticationException;
import org.springframework.security.oauth2.core.oidc.user.OidcUser;
import org.springframework.security.oauth2.core.oidc.OidcIdToken;
import org.springframework.stereotype.Service;

@Service
public class GoogleEmployeeLoginService implements OAuth2UserService<OidcUserRequest, OidcUser> {

    private final OidcUserService oidc = new OidcUserService();
    private final EmployeeRepository employees;

    public GoogleEmployeeLoginService(EmployeeRepository employees) {
        this.employees = employees;
        // The validated Google ID token already contains the requested email claims.
        oidc.setRetrieveUserInfo(request -> false);
    }

    @Override
    public OidcUser loadUser(OidcUserRequest request) {
        return linkToEmployee(oidc.loadUser(request));
    }

    GoogleEmployeePrincipal linkToEmployee(OidcUser user) {
        String subject = verifiedSubject(user.getIdToken());
        return employees.findByGoogleSubjectAndActiveTrue(subject)
                .map(employee -> new GoogleEmployeePrincipal(employee, user))
                .orElseThrow(() -> new OAuth2AuthenticationException("google_account_not_authorized"));
    }

    public static String verifiedSubject(OidcIdToken token) {
        String subject = token.getSubject();
        if (subject == null || subject.isBlank() || subject.length() > 255
                || token.getEmail() == null || token.getEmail().isBlank()
                || !Boolean.TRUE.equals(token.getEmailVerified())) {
            throw new OAuth2AuthenticationException("google_account_not_authorized");
        }

        return subject;
    }
}
