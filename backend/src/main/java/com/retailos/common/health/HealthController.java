package com.retailos.common.health;

import java.time.Clock;
import java.time.Instant;

import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.responses.ApiResponse;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.http.MediaType;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

@RestController
@RequestMapping(path = "/api/v1/health", produces = MediaType.APPLICATION_JSON_VALUE)
public class HealthController {

    private final Clock clock;
    private final String applicationName;
    private final int phase;

    public HealthController(
        Clock clock,
        @Value("${spring.application.name}") String applicationName,
        @Value("${info.app.phase}") int phase
    ) {
        this.clock = clock;
        this.applicationName = applicationName;
        this.phase = phase;
    }

    @GetMapping
    @Operation(summary = "Check whether the RetailOS API is running")
    @ApiResponse(responseCode = "200", description = "Application is running")
    public HealthResponse health() {
        return new HealthResponse("UP", applicationName, "PHASE_" + phase, Instant.now(clock));
    }
}

