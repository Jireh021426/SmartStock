package com.smartstock.security;

import com.smartstock.model.Employee;
import org.springframework.security.oauth2.core.oidc.OidcIdToken;
import org.springframework.security.oauth2.core.oidc.OidcUserInfo;
import org.springframework.security.oauth2.core.oidc.user.OidcUser;

import java.util.Map;

public final class GoogleEmployeePrincipal extends EmployeePrincipal implements OidcUser {

    private static final long serialVersionUID = 1L;
    private final OidcUser googleUser;
    private final long googleLinkVersion;

    public GoogleEmployeePrincipal(Employee employee, OidcUser googleUser) {
        super(employee);
        this.googleUser = googleUser;
        this.googleLinkVersion = employee.getGoogleLinkVersion();
        eraseCredentials();
    }

    public long getGoogleLinkVersion() {
        return googleLinkVersion;
    }

    @Override
    public String getName() {
        return getUsername();
    }

    @Override
    public Map<String, Object> getClaims() {
        return googleUser.getClaims();
    }

    @Override
    public Map<String, Object> getAttributes() {
        return googleUser.getAttributes();
    }

    @Override
    public OidcIdToken getIdToken() {
        return googleUser.getIdToken();
    }

    @Override
    public OidcUserInfo getUserInfo() {
        return googleUser.getUserInfo();
    }
}
