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
