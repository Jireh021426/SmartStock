package com.smartstock.model;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.EnumType;
import jakarta.persistence.Enumerated;
import jakarta.persistence.FetchType;
import jakarta.persistence.ForeignKey;
import jakarta.persistence.GeneratedValue;
import jakarta.persistence.GenerationType;
import jakarta.persistence.Id;
import jakarta.persistence.Index;
import jakarta.persistence.JoinColumn;
import jakarta.persistence.ManyToOne;
import jakarta.persistence.Table;

import java.time.Instant;

@Entity
@Table(name = "employee_google_link_event",
        indexes = @Index(name = "idx_employee_google_link_event_employee", columnList = "employee_id, occurred_at"))
public class EmployeeGoogleLinkEvent {

    public enum Action { INVITED, INVITATION_CANCELLED, LINKED, UNLINKED, EMAIL_APPROVED }

    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    private Long id;

    @ManyToOne(fetch = FetchType.LAZY, optional = false)
    @JoinColumn(name = "employee_id", nullable = false,
            foreignKey = @ForeignKey(name = "fk_employee_google_link_event_employee"))
    private Employee employee;

    @Enumerated(EnumType.STRING)
    @Column(nullable = false, length = 32)
    private Action action;

    @Column(nullable = false, length = 50)
    private String actor;

    @Column(name = "authorized_by", length = 50)
    private String authorizedBy;

    @Column(name = "occurred_at", nullable = false)
    private Instant occurredAt;

    protected EmployeeGoogleLinkEvent() {
    }

    public EmployeeGoogleLinkEvent(Employee employee, Action action, String actor,
                                   String authorizedBy, Instant occurredAt) {
        this.employee = employee;
        this.action = action;
        this.actor = actor;
        this.authorizedBy = authorizedBy;
        this.occurredAt = occurredAt;
    }
}
