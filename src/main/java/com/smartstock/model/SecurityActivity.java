package com.smartstock.model;

import jakarta.persistence.*;
import java.time.LocalDateTime;

@Entity
@Table(indexes = @Index(name = "idx_security_activity_at", columnList = "recorded_at"))
public class SecurityActivity {
    @Id @GeneratedValue(strategy = GenerationType.IDENTITY)
    private Long id;
    @Column(nullable = false, length = 30)
    private String action;
    @Column(nullable = false, length = 255)
    private String actor;
    @Column(nullable = false, length = 50)
    private String operation;
    @Column(nullable = false)
    private LocalDateTime recordedAt;

    protected SecurityActivity() {}

    public SecurityActivity(String action, String actor, String operation, LocalDateTime recordedAt) {
        this.action = action;
        this.actor = actor;
        this.operation = operation;
        this.recordedAt = recordedAt;
    }

    public Long getId() { return id; }
    public String getAction() { return action; }
    public String getActor() { return actor; }
    public String getOperation() { return operation; }
    public LocalDateTime getRecordedAt() { return recordedAt; }
}
