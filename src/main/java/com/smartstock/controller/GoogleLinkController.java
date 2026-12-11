package com.smartstock.controller;

import com.smartstock.config.GoogleLinkOAuth;
import com.smartstock.security.EmployeePrincipal;
import com.smartstock.service.EmployeeService;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import org.springframework.security.core.Authentication;
import org.springframework.stereotype.Controller;
import org.springframework.ui.Model;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestParam;

import java.io.IOException;

@Controller
public class GoogleLinkController {

    private final GoogleLinkOAuth googleOAuth;
    private final EmployeeService employees;

    public GoogleLinkController(GoogleLinkOAuth googleOAuth, EmployeeService employees) {
        this.googleOAuth = googleOAuth;
        this.employees = employees;
    }

    @GetMapping("/google-link")
    public String invitation(HttpServletRequest request, HttpServletResponse response,
                             Authentication authentication, Model model) {
        response.setHeader("Referrer-Policy", "no-referrer");
        boolean linked = authentication.getPrincipal() instanceof EmployeePrincipal employee
                && employees.findById(employee.getEmployeeId()).getGoogleSubject() != null;
        model.addAttribute("canLink", googleOAuth.isEnabled() && GoogleLinkOAuth.passwordEmployee(authentication) != null);
        model.addAttribute("linked", linked);
        model.addAttribute("failed", !linked && request.getParameterMap().containsKey("error"));
        return "google-link";
    }

    @GetMapping("/account")
    public String account(Authentication authentication, Model model) {
        if (authentication.getPrincipal() instanceof EmployeePrincipal principal) {
            var employee = employees.findById(principal.getEmployeeId());
            model.addAttribute("googleEmail", employee.getGoogleEmail());
            model.addAttribute("googleLinked", employee.getGoogleSubject() != null);
            model.addAttribute("passwordSet", employee.getPasswordHash() != null && !employee.getPasswordHash().isBlank());
            model.addAttribute("canLink", googleOAuth.isEnabled() && employee.getGoogleSubject() == null
                    && GoogleLinkOAuth.passwordEmployee(authentication) != null);
        } else {
            model.addAttribute("passwordSet", true);
        }
        return "account";
    }

    @PostMapping("/account/google/link")
    public void beginAccountLink(Authentication authentication, HttpServletRequest request,
                                 HttpServletResponse response) throws IOException {
        var principal = GoogleLinkOAuth.passwordEmployee(authentication);
        if (principal == null) {
            response.sendError(HttpServletResponse.SC_FORBIDDEN);
            return;
        }
        try {
            var employee = employees.findById(principal.getEmployeeId());
            if (employee.getGoogleSubject() != null) throw new IllegalArgumentException("Already linked.");
            googleOAuth.startAccountLink(request, response, principal, employee.getGoogleLinkVersion());
        } catch (IllegalArgumentException failure) {
            response.sendRedirect(request.getContextPath() + "/account?googleError");
        }
    }

    @PostMapping("/google-link")
    public void begin(@RequestParam String invitationCode, Authentication authentication,
                      HttpServletRequest request, HttpServletResponse response) throws IOException {
        response.setHeader("Referrer-Policy", "no-referrer");
        var employee = GoogleLinkOAuth.passwordEmployee(authentication);
        if (employee == null) {
            response.sendError(HttpServletResponse.SC_FORBIDDEN);
            return;
        }
        try {
            googleOAuth.start(request, response, employee, invitationCode);
        } catch (IllegalArgumentException failure) {
            response.sendRedirect(request.getContextPath() + "/google-link?error");
        }
    }
}
