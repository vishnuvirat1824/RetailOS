package com.retailos.auth;

import java.time.Clock;
import java.time.Duration;
import java.util.Map;

import jakarta.validation.Valid;
import jakarta.validation.constraints.Email;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Pattern;
import jakarta.validation.constraints.Size;
import org.springframework.dao.DuplicateKeyException;
import org.springframework.http.*;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.security.oauth2.jwt.Jwt;
import org.springframework.security.web.csrf.CsrfToken;
import org.springframework.web.bind.annotation.*;

@RestController
@RequestMapping("/api/v1/auth")
public class AuthController {
    private static final String COOKIE = "retailos_refresh";
    private final AuthService service;
    private final AuthSettings settings;
    private final Clock clock;

    AuthController(AuthService service, AuthSettings settings, Clock clock) {
        this.service = service;
        this.settings = settings;
        this.clock = clock;
    }

    public record Login(@NotBlank @Size(max = 50) String storeCode,
                        @NotBlank @Size(max = 80) String username,
                        @NotBlank @Size(max = 72) String password) {}

    public record Registration(@NotBlank @Pattern(regexp = "[A-Za-z0-9_.-]{3,80}") String username,
                               @NotBlank @Email @Size(max = 254) String email,
                               @NotBlank @Size(max = 100) String firstName,
                               @NotBlank @Size(min = 12, max = 72) String password,
                               @NotBlank @Pattern(regexp = "STAFF|MANAGER") String role) {}

    public record Access(String accessToken, String tokenType, long expiresIn) {}

    @GetMapping("/csrf")
    public ResponseEntity<Map<String, String>> csrf(CsrfToken token) {
        return ResponseEntity.ok().cacheControl(CacheControl.noStore())
            .body(Map.of("headerName", token.getHeaderName(), "token", token.getToken()));
    }

    @PostMapping("/login")
    public ResponseEntity<Access> login(@Valid @RequestBody Login request) {
        return sessionResponse(service.login(request.storeCode(), request.username(), request.password()));
    }

    @PostMapping("/refresh")
    public ResponseEntity<Access> refresh(@CookieValue(name = COOKIE, required = false) String token) {
        return sessionResponse(service.rotate(token));
    }

    @PostMapping("/logout")
    public ResponseEntity<Void> logout(@CookieValue(name = COOKIE, required = false) String token) {
        service.logout(token);
        return ResponseEntity.noContent().header(HttpHeaders.SET_COOKIE, cookie("", Duration.ZERO))
            .cacheControl(CacheControl.noStore()).build();
    }

    @PostMapping("/register")
    @io.swagger.v3.oas.annotations.security.SecurityRequirement(name = "bearerAuth")
    public ResponseEntity<Map<String, Long>> register(@AuthenticationPrincipal Jwt principal,
                                                       @Valid @RequestBody Registration request) {
        long id = service.register(Long.parseLong(principal.getSubject()), request);
        return ResponseEntity.status(HttpStatus.CREATED).body(Map.of("id", id));
    }

    @GetMapping("/me")
    @io.swagger.v3.oas.annotations.security.SecurityRequirement(name = "bearerAuth")
    public ResponseEntity<AuthService.Profile> me(@AuthenticationPrincipal Jwt principal) {
        return ResponseEntity.ok().cacheControl(CacheControl.noStore())
            .body(service.profile(Long.parseLong(principal.getSubject())));
    }

    @ExceptionHandler(DuplicateKeyException.class)
    public ResponseEntity<ProblemDetail> duplicate() {
        return ResponseEntity.status(HttpStatus.CONFLICT)
            .body(ProblemDetail.forStatusAndDetail(HttpStatus.CONFLICT, "Username or email already exists"));
    }

    private ResponseEntity<Access> sessionResponse(AuthService.Session session) {
        if (session == null) {
            return ResponseEntity.status(HttpStatus.UNAUTHORIZED).cacheControl(CacheControl.noStore()).build();
        }
        return ResponseEntity.ok().cacheControl(CacheControl.noStore())
            .header(HttpHeaders.SET_COOKIE, cookie(session.refreshToken(),
                Duration.between(clock.instant(), session.refreshExpiry())))
            .body(new Access(session.accessToken(), "Bearer", AuthService.ACCESS_TTL.toSeconds()));
    }

    private String cookie(String value, Duration age) {
        return ResponseCookie.from(COOKIE, value).httpOnly(true).secure(settings.secureCookie())
            .sameSite("Strict").path("/api/v1/auth").maxAge(age).build().toString();
    }
}
