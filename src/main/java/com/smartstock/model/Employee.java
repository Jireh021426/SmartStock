
package com.smartstock.model;

import jakarta.persistence.*;
import java.time.Instant;
import java.time.LocalDateTime;

@Entity
@Table(
    name = "employee",
    uniqueConstraints = {
        @UniqueConstraint(
            name = "uk_employee_username",
            columnNames = "username"
        )
    },
    indexes = {
        @Index(name = "uk_employee_google_subject", columnList = "google_subject", unique = true),
        @Index(name = "uk_employee_google_email", columnList = "google_email", unique = true)
    }
)
public class Employee {

    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    private Long id;

    @Column(nullable = false, length = 100)
    private String fullName;

    @Column(nullable = false, length = 50)
    private String username;

    @Column(nullable = false, length = 255)
    private String passwordHash;

    // An administrator provisions this link independently of employee edits.
    @Column(name = "google_subject", length = 255, insertable = false, updatable = false)
    private String googleSubject;

    @Column(name = "google_email", length = 254, insertable = false, updatable = false)
    private String googleEmail;

    @Column(name = "google_linked_at", insertable = false, updatable = false)
    private Instant googleLinkedAt;

    public String getGoogleEmail() {
        return googleEmail;
    }

    public Instant getGoogleLinkedAt() {
        return googleLinkedAt;
    }

    @Column(name = "google_link_version", nullable = false, insertable = false, updatable = false)
    @org.hibernate.annotations.ColumnDefault("0")
    private long googleLinkVersion;

    @Column(name = "google_invite_hash", length = 64, insertable = false, updatable = false)
    private String googleInviteHash;

    @Column(name = "google_invite_expires_at", insertable = false, updatable = false)
    private Instant googleInviteExpiresAt;

    @Column(name = "google_invited_by", length = 50, insertable = false, updatable = false)
    private String googleInvitedBy;

    @Enumerated(EnumType.STRING)
    @Column(nullable = false, length = 20)
    private EmployeeRole role;

    @ManyToOne(fetch = FetchType.LAZY)
    @JoinColumn(name = "location_id")
    private StockLocation assignedLocation;

    @ManyToOne(fetch = FetchType.EAGER)
    @JoinColumn(name = "independent_stall_id")
    private Customer assignedIndependentStall;

    public Customer getAssignedIndependentStall() { return assignedIndependentStall; }
    public void assignIndependentStall(Customer stall) {
        if (role != EmployeeRole.RECEIVER || stall == null || !stall.isIndependentStall() || assignedLocation != null)
            throw new IllegalArgumentException("Independent stall assignment requires a receiver without a company location.");
        assignedIndependentStall = stall;
    }
    public String getAssignmentName() {
        return assignedIndependentStall != null ? assignedIndependentStall.getName() :
                assignedLocation != null ? assignedLocation.getName() : "Not assigned";
    }

    @Column(nullable = false)
    private boolean active = true;

    @Column(nullable = false, updatable = false)
    private LocalDateTime createdAt;

    protected Employee() {
    }

    public Employee(
            String fullName,
            String username,
            String passwordHash,
            EmployeeRole role,
            StockLocation assignedLocation) {

        if (fullName == null || fullName.isBlank()) {
            throw new IllegalArgumentException(
                "Employee name is required."
            );
        }

        if (username == null || username.isBlank()) {
            throw new IllegalArgumentException(
                "Username is required."
            );
        }

        if (passwordHash == null || passwordHash.isBlank()) {
            throw new IllegalArgumentException(
                "Password hash is required."
            );
        }

        if (role == null) {
            throw new IllegalArgumentException(
                "Employee role is required."
            );
        }

        this.fullName = fullName.trim();
        this.username = username.trim();
        this.passwordHash = passwordHash;
        this.role = role;
        this.assignedLocation = assignedLocation;
        this.active = true;
    }

    @PrePersist
    protected void onCreate() {
        createdAt = LocalDateTime.now();
    }

    public Long getId() {
        return id;
    }

    public String getFullName() {
        return fullName;
    }

    public String getUsername() {
        return username;
    }

    public String getPasswordHash() {
        return passwordHash;
    }

    public String getGoogleSubject() {
        return googleSubject;
    }

    public long getGoogleLinkVersion() {
        return googleLinkVersion;
    }

    public boolean hasGoogleLinkInvitation() {
        return googleInviteExpiresAt != null && googleInviteExpiresAt.isAfter(Instant.now());
    }

    public EmployeeRole getRole() {
        return role;
    }

    public StockLocation getAssignedLocation() {
        return assignedLocation;
    }

    public boolean isActive() {
        return active;
    }

    public LocalDateTime getCreatedAt() {
        return createdAt;
    }

    public void rename(String fullName) {
        if (fullName == null || fullName.isBlank() || fullName.trim().length() > 100) {
            throw new IllegalArgumentException("Enter a valid employee name.");
        }
        this.fullName = fullName.trim();
    }

    public void changePassword(String passwordHash) {
        if (passwordHash == null || passwordHash.isBlank()) {
            throw new IllegalArgumentException(
                "Password hash is required."
            );
        }
        this.passwordHash = passwordHash;
    }

    @Column(nullable = false)
    private boolean remittanceReviewer;

    public boolean isRemittanceReviewer() {
        return active && (role == EmployeeRole.ADMIN || role == EmployeeRole.MANAGER
                || (role == EmployeeRole.AUDITOR && remittanceReviewer));
    }

    public void setAuditorRemittanceReview(boolean allowed) {
        if (role != EmployeeRole.AUDITOR || !active) {
            throw new IllegalArgumentException("Select an active auditor.");
        }
        remittanceReviewer = allowed;
    }

    public void changeRole(EmployeeRole role) {
        if (role == null) {
            throw new IllegalArgumentException(
                "Employee role is required."
            );
        }
        if (this.role != role) {
            remittanceReviewer = false;
        }
        this.role = role;
    }

    public void assignLocation(StockLocation location) {
        this.assignedLocation = location;
    }

    public void deactivate() {
        this.active = false;
    }

    public void activate() {
        this.active = true;
    }
}
