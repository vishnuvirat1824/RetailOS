package com.retailos.notification;

import io.swagger.v3.oas.annotations.security.SecurityRequirement;
import jakarta.validation.constraints.Max;
import jakarta.validation.constraints.Min;
import jakarta.validation.constraints.Positive;
import jakarta.validation.constraints.PositiveOrZero;
import org.springframework.http.CacheControl;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.security.oauth2.jwt.Jwt;
import org.springframework.web.bind.annotation.*;
import org.springframework.web.servlet.mvc.method.annotation.SseEmitter;

@RestController
@RequestMapping("/api/v1/notifications")
@SecurityRequirement(name = "bearerAuth")
public class NotificationController {
    private final NotificationService notifications;
    private final NotificationStream stream;

    NotificationController(NotificationService notifications, NotificationStream stream) {
        this.notifications = notifications;
        this.stream = stream;
    }

    @GetMapping
    public ResponseEntity<NotificationService.Page> inbox(@AuthenticationPrincipal Jwt jwt,
        @RequestParam(required = false) NotificationService.Type type,
        @RequestParam(defaultValue = "false") boolean unreadOnly,
        @RequestParam(defaultValue = "0") @Min(0) int page,
        @RequestParam(defaultValue = "20") @Min(1) @Max(100) int size) {
        return ResponseEntity.ok().cacheControl(CacheControl.noStore())
            .body(notifications.list(viewer(jwt), type, unreadOnly, page, size));
    }

    @PutMapping("/{id}/read")
    public ResponseEntity<Void> markRead(@AuthenticationPrincipal Jwt jwt, @PathVariable @Positive long id) {
        notifications.markRead(viewer(jwt), id);
        return ResponseEntity.noContent().build();
    }

    @GetMapping(value = "/stream", produces = MediaType.TEXT_EVENT_STREAM_VALUE)
    public ResponseEntity<SseEmitter> stream(@AuthenticationPrincipal Jwt jwt,
        @RequestHeader(value = "Last-Event-ID", required = false) @PositiveOrZero Long lastEvent,
        @RequestParam(required = false) @PositiveOrZero Long after) {
        return ResponseEntity.ok().contentType(MediaType.TEXT_EVENT_STREAM).cacheControl(CacheControl.noStore())
            .header("X-Accel-Buffering", "no")
            .body(stream.open(viewer(jwt), lastEvent == null ? after : lastEvent, jwt.getExpiresAt()));
    }

    private static NotificationService.Viewer viewer(Jwt jwt) {
        var roles = jwt.getClaimAsStringList("roles");
        return new NotificationService.Viewer(((Number) jwt.getClaim("store_id")).longValue(),
            Long.parseLong(jwt.getSubject()), roles.contains("ADMIN") || roles.contains("MANAGER"));
    }
}
