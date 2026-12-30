package com.retailos.common.health;

import java.time.Instant;

import io.swagger.v3.oas.annotations.media.Schema;

@Schema(description = "Basic application liveness response")
public record HealthResponse(
    @Schema(example = "UP") String status,
    @Schema(example = "retailos-backend") String application,
    @Schema(example = "PHASE_15") String phase,
    Instant timestamp
) {
}

