package com.smartstock.controller;

import com.smartstock.model.OperationalExceptionEvent;
import com.smartstock.model.OperationalExceptionEvent.Action;
import com.smartstock.repository.OperationalExceptionEventRepository;
import com.smartstock.service.OperationalExceptionService;
import com.smartstock.service.OperationalExceptionService.Issue;
import com.smartstock.service.OperationalExceptionService.Severity;
import org.springframework.security.core.Authentication;
import org.springframework.stereotype.Controller;
import org.springframework.ui.Model;
import org.springframework.web.bind.annotation.*;
import org.springframework.web.servlet.mvc.support.RedirectAttributes;
import java.util.*;
import java.util.stream.Collectors;

@Controller
@RequestMapping("/notifications")
public class NotificationController {
    private final OperationalExceptionService exceptions;
    private final OperationalExceptionEventRepository events;

    public NotificationController(OperationalExceptionService exceptions, OperationalExceptionEventRepository events) {
        this.exceptions = exceptions;
        this.events = events;
    }

    @GetMapping
    public String index(@RequestParam(required = false) Severity severity,
                        @RequestParam(defaultValue = "false") boolean unreadOnly,
                        @RequestParam(defaultValue = "false") boolean includeResolved,
                        @RequestParam(defaultValue = "0") int page, Authentication auth, Model model) {
        var issues = exceptions.issues(auth);
        Set<String> read = events.findByActorAndActionOrderByIdAsc(auth.getName(), Action.READ).stream()
                .map(OperationalExceptionEvent::getIssueKey).collect(Collectors.toSet());
        Map<String, List<OperationalExceptionEvent>> history = exceptions.canInvestigate(auth) && !issues.isEmpty()
                ? events.findByIssueKeyInOrderByIdAsc(issues.stream().map(Issue::key).toList()).stream()
                        .filter(e -> e.getAction() != Action.READ)
                        .collect(Collectors.groupingBy(OperationalExceptionEvent::getIssueKey))
                : Map.of();
        Set<String> resolved = history.entrySet().stream().filter(entry -> entry.getValue().stream()
                .map(OperationalExceptionEvent::getAction).filter(a -> a == Action.RESOLVE || a == Action.REOPEN)
                .reduce((previous, current) -> current).orElse(Action.REOPEN) == Action.RESOLVE)
                .map(Map.Entry::getKey).collect(Collectors.toSet());
        var filtered = issues.stream().filter(i -> severity == null || i.severity() == severity)
                .filter(i -> !unreadOnly || !read.contains(i.key()))
                .filter(i -> includeResolved || !resolved.contains(i.key())).toList();
        int size = 30;
        int last = Math.max(0, (filtered.size() - 1) / size);
        int shown = Math.clamp(page, 0, last);
        model.addAttribute("issues", filtered.stream().skip((long) shown * size).limit(size).toList());
        model.addAttribute("read", read);
        model.addAttribute("resolved", resolved);
        model.addAttribute("history", history);
        model.addAttribute("unread", issues.stream()
                .filter(i -> !read.contains(i.key()) && !resolved.contains(i.key())).count());
        model.addAttribute("canInvestigate", exceptions.canInvestigate(auth));
        model.addAttribute("severities", Severity.values());
        model.addAttribute("severity", severity);
        model.addAttribute("unreadOnly", unreadOnly);
        model.addAttribute("includeResolved", includeResolved);
        model.addAttribute("page", shown);
        model.addAttribute("lastPage", last);
        return "notifications";
    }

    @PostMapping("/event")
    public String event(@RequestParam String key, @RequestParam Action action,
                        @RequestParam(required = false) String note, Authentication auth, RedirectAttributes flash) {
        if (action != Action.READ && !exceptions.canInvestigate(auth)) {
            throw new org.springframework.security.access.AccessDeniedException("Investigation access is required.");
        }
        if (exceptions.issues(auth).stream().noneMatch(i -> i.key().equals(key))) {
            flash.addFlashAttribute("error", "The notification is no longer available.");
        } else if (action != Action.READ && (note == null || note.isBlank() || note.trim().length() > 1000)) {
            flash.addFlashAttribute("error", "Enter an investigation note of up to 1,000 characters.");
        } else if (action != Action.READ || events.findByActorAndActionOrderByIdAsc(auth.getName(), Action.READ)
                .stream().noneMatch(e -> e.getIssueKey().equals(key))) {
            events.save(new OperationalExceptionEvent(key, action, auth.getName(),
                    action == Action.READ ? null : note.trim()));
        }
        return "redirect:/notifications";
    }
}
