package com.smartstock.service;

import com.smartstock.model.Employee;
import com.smartstock.model.EmployeeGoogleLinkEvent;
import com.smartstock.model.EmployeeGoogleLinkEvent.Action;
import com.smartstock.security.CredentialFingerprint;
import com.smartstock.security.EmployeePrincipal;
import jakarta.persistence.EntityManager;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.security.SecureRandom;
import java.time.Duration;
import java.time.Instant;
import java.time.OffsetDateTime;
import java.time.ZoneOffset;
import java.util.Base64;
import java.util.HexFormat;
import java.util.regex.Pattern;

@Service
public class EmployeeGoogleLinkService {

    private static final Duration INVITATION_TTL = Duration.ofMinutes(30);
    private static final SecureRandom RANDOM = new SecureRandom();
    private static final Pattern INVITATION_CODE = Pattern.compile("[A-Za-z0-9_-]{43}");
    private static final String CLEAR_INVITATION = """
            google_invite_hash = NULL, google_invite_expires_at = NULL, google_invited_by = NULL
            """;

    private final JdbcTemplate jdbc;
    private final EntityManager entityManager;

    public EmployeeGoogleLinkService(JdbcTemplate jdbc, EntityManager entityManager) {
        this.jdbc = jdbc;
        this.entityManager = entityManager;
    }

    @Transactional
    public String invite(long employeeId, String admin) {
        var employee = lockEmployee(employeeId);
        if (!employee.active() || employee.subject() != null) {
            throw new IllegalArgumentException("Only active employees without a Google link can be invited.");
        }
        byte[] random = new byte[32];
        RANDOM.nextBytes(random);
        String code = Base64.getUrlEncoder().withoutPadding().encodeToString(random);
        Instant now = Instant.now();
        jdbc.update("""
                UPDATE employee
                   SET google_invite_hash = ?, google_invite_expires_at = ?, google_invited_by = ?
                 WHERE id = ?
                """, digest(code), now.plus(INVITATION_TTL).atOffset(ZoneOffset.UTC), admin, employeeId);
        audit(employeeId, Action.INVITED, admin, null, now);
        return code;
    }

    @Transactional(readOnly = true)
    public String prepare(EmployeePrincipal employee, String code) {
        if (code == null || !INVITATION_CODE.matcher(code.strip()).matches()) {
            throw invalidInvitation();
        }
        String hash = digest(code.strip());
        requireInvitation(readEmployee(employee.getEmployeeId(), false), employee, hash, Instant.now());
        return hash;
    }

    @Transactional
    public void complete(EmployeePrincipal principal, String hash, String verifiedSubject) {
        long employeeId = principal.getEmployeeId();
        var employee = lockEmployee(employeeId);
        Instant now = Instant.now();
        requireInvitation(employee, principal, hash, now);
        // The unique subject index is authoritative, including simultaneous claims on different rows.
        jdbc.update("UPDATE employee SET google_subject = ?, " + CLEAR_INVITATION + " WHERE id = ?",
                verifiedSubject, employeeId);
        audit(employeeId, Action.LINKED, principal.getUsername(), employee.invitedBy(), now);
    }

    @Transactional
    public boolean revoke(long employeeId, String admin) {
        var employee = lockEmployee(employeeId);
        if (employee.subject() == null && employee.hash() == null) {
            throw new IllegalArgumentException("This employee has no Google link or invitation.");
        }
        boolean linked = employee.subject() != null;
        jdbc.update("""
                UPDATE employee SET google_subject = NULL, google_link_version = google_link_version + 1,
                """ + CLEAR_INVITATION + " WHERE id = ?", employeeId);
        audit(employeeId, linked ? Action.UNLINKED : Action.INVITATION_CANCELLED, admin, null, Instant.now());
        return linked;
    }

    private LinkState lockEmployee(long employeeId) {
        return readEmployee(employeeId, true);
    }

    private LinkState readEmployee(long employeeId, boolean lock) {
        String query = """
                SELECT active, username, password_hash, google_subject, google_invite_hash,
                       google_invite_expires_at, google_invited_by
                  FROM employee WHERE id = ?
                """;
        return jdbc.query(lock ? query + " FOR UPDATE" : query, (row, index) -> {
            var expiry = row.getObject("google_invite_expires_at", OffsetDateTime.class);
            return new LinkState(row.getBoolean("active"), row.getString("username"),
                    row.getString("password_hash"), row.getString("google_subject"),
                    row.getString("google_invite_hash"), expiry == null ? null : expiry.toInstant(),
                    row.getString("google_invited_by"));
        }, employeeId).stream().findFirst().orElseThrow(EmployeeGoogleLinkService::invalidInvitation);
    }

    private static void requireInvitation(LinkState state, EmployeePrincipal principal, String hash, Instant now) {
        if (!state.active() || state.subject() != null || state.hash() == null || state.expiresAt() == null
                || !now.isBefore(state.expiresAt()) || !state.username().equals(principal.getUsername())
                || !CredentialFingerprint.fromPasswordHash(state.passwordHash()).equals(principal.getCredentialFingerprint())
                || !MessageDigest.isEqual(state.hash().getBytes(StandardCharsets.US_ASCII),
                        hash.getBytes(StandardCharsets.US_ASCII))) {
            throw invalidInvitation();
        }
    }

    private static IllegalArgumentException invalidInvitation() {
        return new IllegalArgumentException("This Google linking invitation is invalid or has expired.");
    }

    private static String digest(String code) {
        try {
            return HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256")
                    .digest(code.getBytes(StandardCharsets.US_ASCII)));
        } catch (NoSuchAlgorithmException ex) {
            throw new IllegalStateException("SHA-256 is unavailable", ex);
        }
    }

    private void audit(long employeeId, Action action, String actor, String authorizedBy, Instant now) {
        var employee = entityManager.getReference(Employee.class, employeeId);
        entityManager.persist(new EmployeeGoogleLinkEvent(employee, action, actor, authorizedBy, now));
    }

    private record LinkState(boolean active, String username, String passwordHash, String subject,
                             String hash, Instant expiresAt, String invitedBy) {}
}
