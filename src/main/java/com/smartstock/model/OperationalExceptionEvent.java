package com.smartstock.model;

import jakarta.persistence.*;
import java.time.LocalDateTime;
import java.time.ZoneId;

@Entity
@Table(indexes = @Index(name = "idx_exception_event_key", columnList = "issue_key, id"))
public class OperationalExceptionEvent {
    public enum Action { READ, NOTE, RESOLVE, REOPEN }

    @Id @GeneratedValue(strategy = GenerationType.IDENTITY)
    private Long id;
    @Column(nullable = false, length = 100) private String issueKey;
    @Enumerated(EnumType.STRING) @Column(nullable = false, length = 16) private Action action;
    @Column(nullable = false, length = 255) private String actor;
    @Column(length = 1000) private String note;
    @Column(nullable = false) private LocalDateTime occurredAt;

    private java.time.LocalDate issueDate;
    @Column(length = 16) private String issueSeverity;
    @Column(length = 255) private String issueLocation;
    @Column(length = 255) private String issueEmployee;
    @Column(length = 255) private String issueDescription;
    @Column(length = 255) private String issueLink;

    public void captureIssue(java.time.LocalDate date, String severity, String location, String employee,
                             String description, String link) {
        issueDate = date;
        issueSeverity = severity;
        issueLocation = location;
        issueEmployee = employee;
        issueDescription = description;
        issueLink = link;
    }

    public java.time.LocalDate getIssueDate() { return issueDate; }
    public String getIssueSeverity() { return issueSeverity; }
    public String getIssueLocation() { return issueLocation; }
    public String getIssueEmployee() { return issueEmployee; }
    public String getIssueDescription() { return issueDescription; }
    public String getIssueLink() { return issueLink; }

    protected OperationalExceptionEvent() {}

    public OperationalExceptionEvent(String issueKey, Action action, String actor, String note) {
        this.issueKey = issueKey;
        this.action = action;
        this.actor = actor;
        this.note = note;
        this.occurredAt = LocalDateTime.now(ZoneId.of("Asia/Manila"));
    }

    public String getIssueKey() { return issueKey; }
    public Action getAction() { return action; }
    public String getActor() { return actor; }
    public String getNote() { return note; }
    public LocalDateTime getOccurredAt() { return occurredAt; }
}
