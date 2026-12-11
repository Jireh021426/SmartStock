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
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;

import java.io.IOException;

@Controller
@RequestMapping("/google-link")
public class GoogleLinkController {

    private final GoogleLinkOAuth googleOAuth;
    private final EmployeeService employees;

    public GoogleLinkController(GoogleLinkOAuth googleOAuth, EmployeeService employees) {
        this.googleOAuth = googleOAuth;
        this.employees = employees;
    }

    @GetMapping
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

    @PostMapping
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
