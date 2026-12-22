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

    private boolean canReadArchive(Authentication auth, String key) {
        if (!exceptions.canInvestigate(auth)) return false;
        if (key.startsWith("remittance-")) {
            return exceptions.canSeeRemittanceOperations(auth);
        }
        if (key.startsWith("security:")) {
            return auth.getAuthorities().stream().anyMatch(a -> a.getAuthority().equals("ROLE_ADMIN"));
        }
        if (key.startsWith("supplier:")) {
            return auth.getAuthorities().stream().anyMatch(a -> a.getAuthority().equals("ROLE_ADMIN")
                    || a.getAuthority().equals("ROLE_MANAGER"));
        }
        return true;
    }

    private List<Issue> available(Authentication auth, boolean showArchived) {
        var current = exceptions.issues(auth);
        if (!showArchived || !exceptions.canInvestigate(auth)) return current;
        Map<String, Issue> byKey = new LinkedHashMap<>();
        current.forEach(issue -> byKey.put(issue.key(), issue));
        for (var event : events.findByActionNotAndIssueDateIsNotNullOrderByIdDesc(Action.READ)) {
            if (canReadArchive(auth, event.getIssueKey())) {
                byKey.putIfAbsent(event.getIssueKey(), new Issue(event.getIssueKey(),
                        Severity.valueOf(event.getIssueSeverity()), event.getIssueDate(), event.getIssueLocation(),
                        event.getIssueEmployee(), event.getIssueDescription(), event.getIssueLink()));
            }
        }
        return List.copyOf(byKey.values());
    }

    @GetMapping
    public String index(@RequestParam(required = false) Severity severity,
                        @RequestParam(defaultValue = "false") boolean unreadOnly,
                        @RequestParam(defaultValue = "false") boolean includeResolved,
                        @RequestParam(defaultValue = "false") boolean inbox,
                        @RequestParam(defaultValue = "0") int page, Authentication auth, Model model) {
        var issues = available(auth, includeResolved);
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
        if (inbox) {
            model.addAttribute("issues", filtered);
            model.addAttribute("read", read);
            return "fragments/inbox";
        }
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

    @PostMapping("/read")
    @ResponseBody
    public Map<String, Integer> markRead(@RequestParam Set<String> keys, Authentication auth) {
        var read = events.findByActorAndActionOrderByIdAsc(auth.getName(), Action.READ).stream()
                .map(OperationalExceptionEvent::getIssueKey).collect(Collectors.toSet());
        var updates = exceptions.issues(auth).stream().map(Issue::key).distinct()
                .filter(keys::contains).filter(key -> !read.contains(key))
                .map(key -> new OperationalExceptionEvent(key, Action.READ, auth.getName(), null)).toList();
        events.saveAll(updates);
        return Map.of("updated", updates.size());
    }

    @PostMapping("/event")
    public String event(@RequestParam String key, @RequestParam Action action,
                        @RequestParam(required = false) String note, Authentication auth, RedirectAttributes flash) {
        if (action != Action.READ && !exceptions.canInvestigate(auth)) {
            throw new org.springframework.security.access.AccessDeniedException("Investigation access is required.");
        }
        Issue issue = available(auth, true).stream().filter(i -> i.key().equals(key)).findFirst().orElse(null);
        if (issue == null) {
            flash.addFlashAttribute("error", "The notification is no longer available.");
        } else if (action != Action.READ && (note == null || note.isBlank() || note.trim().length() > 1000)) {
            flash.addFlashAttribute("error", "Enter an investigation note of up to 1,000 characters.");
        } else if (action != Action.READ || events.findByActorAndActionOrderByIdAsc(auth.getName(), Action.READ)
                .stream().noneMatch(e -> e.getIssueKey().equals(key))) {
            var event = new OperationalExceptionEvent(key, action, auth.getName(),
                    action == Action.READ ? null : note.trim());
            if (action != Action.READ) {
                event.captureIssue(issue.date(), issue.severity().name(), issue.location(), issue.employee(),
                        issue.description(), issue.link());
            }
            events.save(event);
        }
        return "redirect:/notifications";
    }
}
