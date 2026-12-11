package com.smartstock.controller;

import jakarta.servlet.http.HttpServletRequest;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.beans.factory.annotation.Qualifier;
import org.springframework.security.oauth2.client.registration.ClientRegistrationRepository;
import org.springframework.stereotype.Controller;
import org.springframework.ui.Model;
import org.springframework.web.bind.annotation.GetMapping;

@Controller
public class LoginController {

    private final ObjectProvider<ClientRegistrationRepository> registrations;

    public LoginController(
            @Qualifier("googleClientRegistration") ObjectProvider<ClientRegistrationRepository> registrations) {
        this.registrations = registrations;
    }

    // Serves templates/login.html for /login and any
    // /login?something address (error, logout, session...).
    @GetMapping("/login")
    public String login(HttpServletRequest request, Model model) {
        model.addAttribute("googleEnabled", registrations.getIfAvailable() != null);
        model.addAttribute("googleDenied", request.getParameterMap().containsKey("googleDenied"));
        model.addAttribute("googleError", request.getParameterMap().containsKey("googleError"));
        return "login";
    }
}
