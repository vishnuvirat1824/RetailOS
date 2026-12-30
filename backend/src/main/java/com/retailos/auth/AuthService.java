package com.retailos.auth;

import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.security.SecureRandom;
import java.sql.Timestamp;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.util.Base64;
import java.util.HexFormat;
import java.util.List;
import java.util.UUID;

import org.springframework.http.HttpStatus;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.security.oauth2.jose.jws.MacAlgorithm;
import org.springframework.security.oauth2.jwt.*;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.server.ResponseStatusException;

@Service
class AuthService {
    static final Duration ACCESS_TTL = Duration.ofMinutes(10);
    static final Duration REFRESH_TTL = Duration.ofDays(7);
    private static final SecureRandom RANDOM = new SecureRandom();

    private final JdbcTemplate jdbc;
    private final PasswordEncoder passwords;
    private final JwtEncoder jwt;
    private final Clock clock;
    private final String dummyHash;

    AuthService(JdbcTemplate jdbc, PasswordEncoder passwords, JwtEncoder jwt, Clock clock) {
        this.jdbc = jdbc;
        this.passwords = passwords;
        this.jwt = jwt;
        this.clock = clock;
        this.dummyHash = passwords.encode(UUID.randomUUID().toString());
    }

    record Profile(long id, long storeId, String username, List<String> roles) {}
    record Session(String accessToken, String refreshToken, Instant refreshExpiry) {}
    private record LoginUser(long id, String hash, String status, int failures, Instant lockedUntil) {}
    private record Refresh(long id, long userId, String family, Instant expires, boolean revoked) {}

    @Transactional
    public void bootstrap(String password) {
        if (password == null || password.isBlank()) {
            return;
        }
        long store = jdbc.queryForObject(
            "SELECT id FROM store_settings WHERE store_code = 'MAIN' FOR UPDATE", Long.class);
        Integer existing = jdbc.queryForObject("SELECT COUNT(*) FROM users WHERE store_id = ?", Integer.class, store);
        if (existing == 0) {
            createUser(store, "admin", "admin@retailos.invalid", "Administrator", password, "ADMIN", null);
        }
    }

    @Transactional
    public long register(long administrator, AuthController.Registration request) {
        Profile actor = profile(administrator);
        if (!actor.roles().contains("ADMIN")) {
            throw new ResponseStatusException(HttpStatus.FORBIDDEN);
        }
        return createUser(actor.storeId(), request.username(), request.email(),
            request.firstName(), request.password(), request.role(), administrator);
    }

    private long createUser(long store, String username, String email, String firstName,
                            String password, String role, Long assignedBy) {
        if (password.length() < 12 || password.getBytes(StandardCharsets.UTF_8).length > 72) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "Password must be at least 12 characters and at most 72 UTF-8 bytes");
        }
        jdbc.update("""
            INSERT INTO users (store_id, employee_code, username, email, password_hash, first_name)
            VALUES (?, ?, ?, ?, ?, ?)
            """, store, UUID.randomUUID().toString(), username, email, passwords.encode(password), firstName);
        long user = jdbc.queryForObject("SELECT id FROM users WHERE store_id = ? AND username = ?", Long.class, store, username);
        int assigned = jdbc.update("""
            INSERT INTO user_roles (user_id, role_id, assigned_by)
            SELECT ?, id, ? FROM roles WHERE role_name = ? AND active = TRUE
            """, user, assignedBy, role);
        if (assigned != 1) {
            throw new ResponseStatusException(HttpStatus.CONFLICT, "Role is unavailable");
        }
        return user;
    }

    @Transactional
    public Session login(String storeCode, String username, String password) {
        var candidates = jdbc.query("""
            SELECT u.id, password_hash, u.status, failed_login_attempts, locked_until
            FROM users u JOIN store_settings s ON s.id = u.store_id
            WHERE s.store_code = ? AND u.username = ? AND s.active = TRUE FOR UPDATE OF u
            """, (rs, row) -> new LoginUser(rs.getLong(1), rs.getString(2), rs.getString(3),
                rs.getInt(4), rs.getTimestamp(5) == null ? null : rs.getTimestamp(5).toInstant()), storeCode, username);
        LoginUser user = candidates.isEmpty() ? null : candidates.getFirst();
        boolean valid = password.getBytes(StandardCharsets.UTF_8).length <= 72
            && passwords.matches(password, user == null ? dummyHash : user.hash());
        Instant now = clock.instant();
        if (user == null || !"ACTIVE".equals(user.status())
            || (user.lockedUntil() != null && user.lockedUntil().isAfter(now))) {
            return null;
        }
        if (!valid) {
            int failures = user.lockedUntil() == null ? user.failures() + 1 : 1;
            jdbc.update("UPDATE users SET failed_login_attempts = ?, locked_until = ? WHERE id = ?",
                failures, failures >= 5 ? Timestamp.from(now.plusSeconds(900)) : null, user.id());
            return null;
        }
        jdbc.update("UPDATE users SET failed_login_attempts = 0, locked_until = NULL, last_login_at = ? WHERE id = ?",
            Timestamp.from(now), user.id());
        return issue(profile(user.id()), UUID.randomUUID().toString(), now.plus(REFRESH_TTL));
    }

    public Profile profile(long user) {
        return jdbc.query("""
            SELECT u.id, u.store_id, u.username FROM users u JOIN store_settings s ON s.id = u.store_id
            WHERE u.id = ? AND u.status = 'ACTIVE' AND s.active = TRUE
            """, (rs, row) -> new Profile(rs.getLong(1), rs.getLong(2), rs.getString(3),
                jdbc.queryForList("""
                    SELECT r.role_name FROM roles r JOIN user_roles ur ON ur.role_id = r.id
                    WHERE ur.user_id = ? AND r.active = TRUE ORDER BY r.role_name
                    """, String.class, user)), user).stream().findFirst()
            .orElseThrow(() -> new ResponseStatusException(HttpStatus.UNAUTHORIZED));
    }

    @Transactional
    public Session rotate(String raw) {
        Refresh previous = lockToken(raw);
        if (previous == null || !previous.expires().isAfter(clock.instant())) {
            return null;
        }
        if (previous.revoked()) {
            revokeFamily(previous.family(), "REPLAY");
            return null;
        }
        Session next = issue(profile(previous.userId()), previous.family(), previous.expires());
        long replacement = jdbc.queryForObject("SELECT id FROM refresh_tokens WHERE token_hash = ?", Long.class,
            hash(next.refreshToken()));
        jdbc.update("""
            UPDATE refresh_tokens SET revoked_at = ?, revocation_reason = 'ROTATED', replaced_by_token_id = ?
            WHERE id = ?
            """, Timestamp.from(clock.instant()), replacement, previous.id());
        return next;
    }

    @Transactional
    public void logout(String raw) {
        Refresh token = lockToken(raw);
        if (token != null) {
            revokeFamily(token.family(), "LOGOUT");
        }
    }

    private Refresh lockToken(String raw) {
        if (raw == null || !raw.matches("[A-Za-z0-9_-]{43}")) {
            return null;
        }
        String hash = hash(raw);
        List<Long> owners = jdbc.queryForList("SELECT user_id FROM refresh_tokens WHERE token_hash = ?", Long.class, hash);
        if (owners.isEmpty()) {
            return null;
        }
        jdbc.queryForList("SELECT id FROM users WHERE id = ? FOR UPDATE", Long.class, owners.getFirst());
        return jdbc.query("""
            SELECT id, user_id, token_family, expires_at, revoked_at FROM refresh_tokens
            WHERE token_hash = ? FOR UPDATE
            """, (rs, row) -> new Refresh(rs.getLong(1), rs.getLong(2), rs.getString(3),
                rs.getTimestamp(4).toInstant(), rs.getTimestamp(5) != null), hash).stream().findFirst().orElse(null);
    }

    private void revokeFamily(String family, String reason) {
        jdbc.update("UPDATE refresh_tokens SET revoked_at = ?, revocation_reason = ? WHERE token_family = ? AND revoked_at IS NULL",
            Timestamp.from(clock.instant()), reason, family);
    }

    private Session issue(Profile profile, String family, Instant refreshExpiry) {
        byte[] bytes = new byte[32];
        RANDOM.nextBytes(bytes);
        String token = Base64.getUrlEncoder().withoutPadding().encodeToString(bytes);
        jdbc.update("INSERT INTO refresh_tokens (user_id, token_hash, token_family, expires_at) VALUES (?, ?, ?, ?)",
            profile.id(), hash(token), family, Timestamp.from(refreshExpiry));
        Instant now = clock.instant();
        var claims = JwtClaimsSet.builder().issuer(AuthConfiguration.ISSUER)
            .subject(Long.toString(profile.id())).issuedAt(now).expiresAt(now.plus(ACCESS_TTL))
            .claim("roles", profile.roles()).claim("store_id", profile.storeId()).build();
        String access = jwt.encode(JwtEncoderParameters.from(JwsHeader.with(MacAlgorithm.HS256).build(), claims))
            .getTokenValue();
        return new Session(access, token, refreshExpiry);
    }

    private static String hash(String raw) {
        try {
            return HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256")
                .digest(raw.getBytes(StandardCharsets.US_ASCII)));
        } catch (NoSuchAlgorithmException exception) {
            throw new IllegalStateException("SHA-256 unavailable", exception);
        }
    }
}
