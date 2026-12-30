package com.retailos.notification;

import java.io.IOException;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.util.Map;
import java.util.concurrent.Executors;
import java.util.concurrent.Semaphore;
import java.util.concurrent.atomic.AtomicBoolean;

import jakarta.annotation.PreDestroy;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.stereotype.Component;
import org.springframework.web.server.ResponseStatusException;
import org.springframework.web.servlet.mvc.method.annotation.SseEmitter;

@Component
class NotificationStream {
    private static final Logger LOG = LoggerFactory.getLogger(NotificationStream.class);
    private static final Duration MAX_SESSION = Duration.ofMinutes(5);
    private static final Duration POLL_INTERVAL = Duration.ofSeconds(1);
    private static final Duration HEARTBEAT = Duration.ofSeconds(15);
    private final Semaphore slots = new Semaphore(128);
    private final java.util.concurrent.ExecutorService workers = Executors.newVirtualThreadPerTaskExecutor();
    private final NotificationService notifications;
    private final Clock clock;

    NotificationStream(NotificationService notifications, Clock clock) {
        this.notifications = notifications;
        this.clock = clock;
    }

    SseEmitter open(NotificationService.Viewer viewer, Long requestedCursor, Instant expiresAt) {
        notifications.requireActive(viewer);
        Instant now = clock.instant();
        if (expiresAt == null || !expiresAt.isAfter(now)) {
            throw new ResponseStatusException(HttpStatus.UNAUTHORIZED, "Access token expired");
        }
        Instant maximum = now.plus(MAX_SESSION);
        Instant deadline = maximum.isBefore(expiresAt) ? maximum : expiresAt;
        long cursor = requestedCursor == null ? notifications.latest(viewer) : requestedCursor;
        if (!slots.tryAcquire()) {
            throw new ResponseStatusException(HttpStatus.SERVICE_UNAVAILABLE, "Too many active streams");
        }
        var emitter = new SseEmitter(Math.max(1, Duration.between(now, deadline).toMillis()));
        var open = new AtomicBoolean(true);
        emitter.onCompletion(() -> open.set(false));
        emitter.onTimeout(() -> {
            open.set(false);
            emitter.complete();
        });
        emitter.onError(error -> open.set(false));
        try {
            workers.execute(() -> stream(viewer, cursor, deadline, open, emitter));
        } catch (java.util.concurrent.RejectedExecutionException exception) {
            slots.release();
            throw new ResponseStatusException(HttpStatus.SERVICE_UNAVAILABLE, "Notification stream is shutting down");
        }
        return emitter;
    }

    private void stream(NotificationService.Viewer viewer, long cursor, Instant deadline, AtomicBoolean open,
                        SseEmitter emitter) {
        try {
            emitter.send(SseEmitter.event().name("ready").reconnectTime(1000)
                .data(Map.of("cursor", cursor), MediaType.APPLICATION_JSON));
            Instant nextHeartbeat = clock.instant().plus(HEARTBEAT);
            while (open.get() && clock.instant().isBefore(deadline)) {
                if (!clock.instant().isBefore(nextHeartbeat)) {
                    notifications.requireActive(viewer);
                    emitter.send(SseEmitter.event().comment("keepalive"));
                    nextHeartbeat = clock.instant().plus(HEARTBEAT);
                }
                var batch = notifications.after(viewer, cursor);
                for (var notice : batch) {
                    if (!open.get() || !clock.instant().isBefore(deadline)) {
                        break;
                    }
                    emitter.send(SseEmitter.event().id(Long.toString(notice.id())).name("notification")
                        .data(notice, MediaType.APPLICATION_JSON));
                    cursor = notice.id();
                }
                if (batch.size() < 50) {
                    Thread.sleep(POLL_INTERVAL);
                }
            }
            emitter.complete();
        } catch (IOException disconnected) {
            LOG.debug("Notification stream connection closed by client");
        } catch (InterruptedException interrupted) {
            Thread.currentThread().interrupt();
            emitter.complete();
        } catch (RuntimeException exception) {
            LOG.debug("Notification stream stopped", exception);
            emitter.complete();
        } finally {
            slots.release();
        }
    }

    @PreDestroy
    void shutdown() {
        workers.shutdownNow();
    }
}
