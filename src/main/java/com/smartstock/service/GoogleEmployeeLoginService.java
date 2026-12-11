package com.smartstock.service;

import org.springframework.dao.DuplicateKeyException;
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
    private final EmployeeGoogleLinkService links;

    public GoogleEmployeeLoginService(EmployeeGoogleLinkService links) {
        this.links = links;
        // The validated Google ID token already contains the requested email claims.
        oidc.setRetrieveUserInfo(request -> false);
    }

    @Override
    public OidcUser loadUser(OidcUserRequest request) {
        return linkToEmployee(oidc.loadUser(request));
    }

    GoogleEmployeePrincipal linkToEmployee(OidcUser user) {
        String subject = verifiedSubject(user.getIdToken());
        try {
            return new GoogleEmployeePrincipal(links.signIn(subject, user.getIdToken().getEmail()), user);
        } catch (DuplicateKeyException | IllegalArgumentException failure) {
            throw new OAuth2AuthenticationException("google_account_not_authorized");
        }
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
