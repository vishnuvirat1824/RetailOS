package com.retailos.config;

import java.time.DateTimeException;
import java.time.ZoneId;
import java.util.List;

import jakarta.validation.Valid;
import jakarta.validation.constraints.*;
import org.springframework.http.HttpStatus;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.security.oauth2.jwt.Jwt;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.bind.annotation.*;
import org.springframework.web.server.ResponseStatusException;

@RestController
@RequestMapping("/api/v1/workspace")
public class WorkspaceController {
    private final JdbcClient jdbc;

    WorkspaceController(JdbcClient jdbc) {
        this.jdbc = jdbc;
    }

    public record Store(String code, String name, String currency, String timezone, int lowStockThreshold,
                        boolean taxInclusive, long version) {}
    public record StoreInput(@NotBlank @Size(max = 150) String name, @NotBlank @Size(max = 50) String timezone,
                             @NotNull @PositiveOrZero Integer lowStockThreshold, @NotNull Boolean taxInclusive,
                             @NotNull @PositiveOrZero Long version) {}
    public record Employee(long id, String username, String email, String firstName, String status, String roles) {}
    public record Employees(List<Employee> items, int page, int size, long total) {}

    @GetMapping("/store")
    public Store store(@AuthenticationPrincipal Jwt jwt) {
        return readStore(storeId(jwt));
    }

    @PutMapping("/store")
    @Transactional
    public Store save(@AuthenticationPrincipal Jwt jwt, @Valid @RequestBody StoreInput request) {
        String zone;
        try {
            zone = ZoneId.of(request.timezone().strip()).getId();
        } catch (DateTimeException exception) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "Use a valid time zone such as Asia/Kolkata");
        }
        long id = storeId(jwt);
        int updated = jdbc.sql("""
            UPDATE store_settings SET store_name=?, timezone=?, low_stock_threshold=?, tax_inclusive=?, version=version+1
            WHERE id=? AND active AND version=?
            """).params(request.name().strip(), zone, request.lowStockThreshold(), request.taxInclusive(), id,
                request.version()).update();
        if (updated != 1) {
            throw new ResponseStatusException(HttpStatus.CONFLICT, "Settings changed. Reload and try again.");
        }
        return readStore(id);
    }

    @GetMapping("/users")
    @Transactional(readOnly = true)
    public Employees users(@AuthenticationPrincipal Jwt jwt, @RequestParam(defaultValue = "0") @Min(0) int page,
                           @RequestParam(defaultValue = "20") @Min(1) @Max(100) int size) {
        long store = storeId(jwt);
        long total = jdbc.sql("SELECT COUNT(*) FROM users WHERE store_id=?").param(store).query(Long.class).single();
        var items = jdbc.sql("""
            SELECT u.id,u.username,u.email,u.first_name,u.status,
              (SELECT GROUP_CONCAT(r.role_name ORDER BY r.role_name SEPARATOR ', ') FROM user_roles ur
                JOIN roles r ON r.id=ur.role_id WHERE ur.user_id=u.id AND r.active) AS roles
            FROM users u WHERE u.store_id=? ORDER BY u.username,u.id LIMIT ? OFFSET ?
            """).params(store, size, (long) page * size).query((rs, row) -> new Employee(rs.getLong(1),
                rs.getString(2), rs.getString(3), rs.getString(4), rs.getString(5), rs.getString(6))).list();
        return new Employees(items, page, size, total);
    }

    private Store readStore(long id) {
        return jdbc.sql("""
            SELECT store_code,store_name,currency_code,timezone,low_stock_threshold,tax_inclusive,version
            FROM store_settings WHERE id=? AND active
            """).param(id).query((rs, row) -> new Store(rs.getString(1), rs.getString(2), rs.getString(3),
                rs.getString(4), rs.getInt(5), rs.getBoolean(6), rs.getLong(7))).optional()
            .orElseThrow(() -> new ResponseStatusException(HttpStatus.NOT_FOUND, "Store not found"));
    }

    private static long storeId(Jwt jwt) {
        return ((Number) jwt.getClaim("store_id")).longValue();
    }
}
