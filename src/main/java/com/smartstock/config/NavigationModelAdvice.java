
package com.smartstock.config;

import com.smartstock.model.PhysicalStockAudit;
import com.smartstock.repository.PhysicalStockAuditRepository;
import org.springframework.security.core.Authentication;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.stereotype.Controller;
import org.springframework.web.bind.annotation.ControllerAdvice;
import org.springframework.web.bind.annotation.ModelAttribute;

@ControllerAdvice(annotations = Controller.class)
public class NavigationModelAdvice {

    private final PhysicalStockAuditRepository auditRepository;
    private final com.smartstock.repository.EmployeeRepository employees;

    public NavigationModelAdvice(PhysicalStockAuditRepository auditRepository, com.smartstock.repository.EmployeeRepository employees) {
        this.auditRepository = auditRepository;
        this.employees = employees;
    }

    @ModelAttribute("pendingAuditCount")
    public long pendingAuditCount(Authentication authentication) {
        NavigationPermissions permissions = new NavigationPermissions(authentication);

        if (!permissions.isAdmin() && !permissions.isManager()) {
            return 0L;
        }

        return auditRepository.countByStatus(PhysicalStockAudit.Status.PENDING);
    }

    @ModelAttribute("auditorRemittanceReview")
    public boolean auditorRemittanceReview(Authentication auth) {
        return auth != null && auth.getAuthorities().stream().anyMatch(a -> a.getAuthority().equals("ROLE_AUDITOR"))
                && employees.findByUsername(auth.getName().toLowerCase(java.util.Locale.ROOT))
                        .filter(com.smartstock.model.Employee::isRemittanceReviewer).isPresent();
    }

    @ModelAttribute("nav")
    public NavigationPermissions navigationPermissions() {

        Authentication authentication =
                SecurityContextHolder.getContext().getAuthentication();

        return new NavigationPermissions(authentication);
    }

    @ModelAttribute("currentUsername")
    public String currentUsername(Authentication authentication) {
        if (authentication == null || !authentication.isAuthenticated()) {
            return "Account";
        }
        return authentication.getName();
    }

    public static class NavigationPermissions {

        private final boolean admin;
        private final boolean manager;
        private final boolean cashier;
        private final boolean sender;
        private final boolean receiver;
        private final boolean auditor;

        public NavigationPermissions(Authentication authentication) {

            this.admin = hasRole(authentication, "ADMIN");
            this.manager = hasRole(authentication, "MANAGER");
            this.cashier = hasRole(authentication, "CASHIER");
            this.sender = hasRole(authentication, "SENDER");
            this.receiver = hasRole(authentication, "RECEIVER");
            this.auditor = hasRole(authentication, "AUDITOR");
        }

        private static boolean hasRole(
                Authentication authentication,
                String role) {

            if (authentication == null ||
                    !authentication.isAuthenticated()) {
                return false;
            }

            return authentication.getAuthorities().stream()
                    .anyMatch(authority ->
                            ("ROLE_" + role).equals(
                                    authority.getAuthority()));
        }

        public boolean isAdmin() {
            return admin;
        }

        public boolean isManager() {
            return manager;
        }

        public boolean isCashier() {
            return cashier;
        }

        public boolean isSender() {
            return sender;
        }

        public boolean isReceiver() {
            return receiver;
        }

        public boolean isAuditor() {
            return auditor;
        }

        public boolean isCanViewLocations() {
            return admin || manager || auditor;
        }

        public boolean isCanViewTransfers() {
            return admin || manager || sender || receiver || auditor;
        }

        public boolean isCanViewAudits() {
            return admin || manager || auditor;
        }

        public boolean isCanViewRemittances() {
            return admin || manager || cashier;
        }
    }
}
