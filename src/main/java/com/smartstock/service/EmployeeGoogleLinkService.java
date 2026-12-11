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
import java.util.Locale;
import java.util.Objects;
import java.util.Optional;

import org.springframework.dao.DuplicateKeyException;
import org.springframework.security.oauth2.core.OAuth2AuthenticationException;
import java.util.regex.Pattern;

@Service
public class EmployeeGoogleLinkService {

    private static final Duration INVITATION_TTL = Duration.ofMinutes(30);
    private static final SecureRandom RANDOM = new SecureRandom();
    private static final Pattern INVITATION_CODE = Pattern.compile("[A-Za-z0-9_-]{43}");
    private static final Pattern GOOGLE_EMAIL = Pattern.compile(
            "[a-z0-9!#$%&'*+/=?^_`{|}~-]+(?:\\.[a-z0-9!#$%&'*+/=?^_`{|}~-]+)*"
                    + "@[a-z0-9](?:[a-z0-9-]{0,61}[a-z0-9])?"
                    + "(?:\\.[a-z0-9](?:[a-z0-9-]{0,61}[a-z0-9])?)*");
    private static final String CLEAR_INVITATION = """
            google_invite_hash = NULL, google_invite_expires_at = NULL, google_invited_by = NULL
            """;

    private final JdbcTemplate jdbc;
    private final EntityManager entityManager;

    public EmployeeGoogleLinkService(JdbcTemplate jdbc, EntityManager entityManager) {
        this.jdbc = jdbc;
        this.entityManager = entityManager;
    }

    public static class EmailError extends IllegalArgumentException {
        public EmailError(String message) {
            super(message);
        }
    }

    private static String normalizedEmail(String rawEmail) {
        if (rawEmail == null || rawEmail.isBlank()) return null;
        String email = rawEmail.strip().toLowerCase(Locale.ROOT);
        if (email.length() > 254 || email.indexOf('@') > 64 || !GOOGLE_EMAIL.matcher(email).matches()) {
            throw new EmailError("Enter a valid Google email.");
        }
        return email;
    }

    @Transactional
    public void approveEmail(long employeeId, String rawEmail, String admin) {
        String email = normalizedEmail(rawEmail);
        var employee = lockEmployee(employeeId);
        if (Objects.equals(employee.email(), email)) return;
        if (employee.subject() != null || employee.email() != null) requirePassword(employee);
        try {
            jdbc.update("""
                    UPDATE employee SET google_email = ?, google_subject = NULL, google_linked_at = NULL,
                    google_link_version = google_link_version + 1,
                    """ + CLEAR_INVITATION + " WHERE id = ?", email, employeeId);
        } catch (DuplicateKeyException failure) {
            throw new EmailError("Google email is already in use.");
        }
        Instant now = Instant.now();
        if (employee.subject() != null || employee.email() != null) {
            audit(employeeId, Action.UNLINKED, admin, null, now);
        }
        if (email != null) audit(employeeId, Action.EMAIL_APPROVED, admin, null, now);
    }

    @Transactional
    public Employee signIn(String subject, String verifiedEmail) {
        var existing = findId("SELECT id FROM employee WHERE google_subject = ?", subject);
        String email = existing.isEmpty() ? normalizedEmail(verifiedEmail) : null;
        long id = existing.or(() -> findId("SELECT id FROM employee WHERE google_email = ?", email))
                .orElseThrow(EmployeeGoogleLinkService::unauthorized);
        var employee = lockEmployee(id);
        if (!employee.active()) throw unauthorized();
        if (!subject.equals(employee.subject())) {
            if (existing.isPresent() || employee.subject() != null || !email.equals(employee.email())) {
                throw unauthorized();
            }
            saveLink(id, subject, email, employee.username(), null, Instant.now());
        }
        return entityManager.find(Employee.class, id);
    }

    private Optional<Long> findId(String sql, String value) {
        return jdbc.queryForList(sql, Long.class, value).stream().findFirst();
    }

    private static OAuth2AuthenticationException unauthorized() {
        return new OAuth2AuthenticationException("google_account_not_authorized");
    }

    private static void requirePassword(LinkState employee) {
        if (employee.passwordHash() == null || employee.passwordHash().isBlank()) {
            throw new IllegalArgumentException("Set a password first.");
        }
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
        saveLink(employeeId, verifiedSubject, employee.email(), principal.getUsername(), employee.invitedBy(), now);
    }

    @Transactional
    public void linkOwnAccount(EmployeePrincipal principal, long expectedVersion, String subject, String email) {
        long id = principal.getEmployeeId();
        var employee = lockEmployee(id);
        if (!employee.active() || employee.subject() != null || employee.version() != expectedVersion
                || !employee.username().equals(principal.getUsername())
                || !CredentialFingerprint.fromPasswordHash(employee.passwordHash()).equals(principal.getCredentialFingerprint())) {
            throw new IllegalArgumentException("Google linking is unavailable.");
        }
        saveLink(id, subject, normalizedEmail(email), principal.getUsername(), null, Instant.now());
    }

    @Transactional
    public void complete(EmployeePrincipal principal, String hash, String verifiedSubject, String verifiedEmail) {
        long id = principal.getEmployeeId();
        var employee = lockEmployee(id);
        Instant now = Instant.now();
        requireInvitation(employee, principal, hash, now);
        saveLink(id, verifiedSubject, normalizedEmail(verifiedEmail), principal.getUsername(), employee.invitedBy(), now);
    }

    private void saveLink(long id, String subject, String email, String actor, String admin, Instant now) {
        jdbc.update("""
                UPDATE employee SET google_subject = ?, google_email = ?, google_linked_at = ?,
                """ + CLEAR_INVITATION + " WHERE id = ?", subject, email, now.atOffset(ZoneOffset.UTC), id);
        audit(id, Action.LINKED, actor, admin, now);
    }

    @Transactional
    public boolean revoke(long employeeId, String admin) {
        var employee = lockEmployee(employeeId);
        if (employee.subject() == null && employee.email() == null && employee.hash() == null) {
            throw new IllegalArgumentException("This employee has no Google link or invitation.");
        }
        boolean linked = employee.subject() != null || employee.email() != null;
        if (linked) requirePassword(employee);
        jdbc.update("""
                UPDATE employee SET google_subject = NULL, google_email = NULL, google_linked_at = NULL,
                    google_link_version = google_link_version + 1,
                """ + CLEAR_INVITATION + " WHERE id = ?", employeeId);
        audit(employeeId, linked ? Action.UNLINKED : Action.INVITATION_CANCELLED, admin, null, Instant.now());
        return linked;
    }

    private LinkState lockEmployee(long employeeId) {
        return readEmployee(employeeId, true);
    }

    private LinkState readEmployee(long employeeId, boolean lock) {
        String query = """
                SELECT active, username, password_hash, google_subject, google_email, google_invite_hash,
                       google_invite_expires_at, google_invited_by, google_link_version
                  FROM employee WHERE id = ?
                """;
        return jdbc.query(lock ? query + " FOR UPDATE" : query, (row, index) -> {
            var expiry = row.getObject("google_invite_expires_at", OffsetDateTime.class);
            return new LinkState(row.getBoolean("active"), row.getString("username"),
                    row.getString("password_hash"), row.getString("google_subject"),
                    row.getString("google_email"), row.getString("google_invite_hash"), expiry == null ? null : expiry.toInstant(),
                    row.getString("google_invited_by"), row.getLong("google_link_version"));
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
                             String email, String hash, Instant expiresAt, String invitedBy, long version) {}
}
