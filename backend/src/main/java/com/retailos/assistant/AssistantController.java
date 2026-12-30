package com.retailos.assistant;

import io.swagger.v3.oas.annotations.security.SecurityRequirement;
import jakarta.validation.Valid;
import org.springframework.http.CacheControl;
import org.springframework.http.ResponseEntity;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.security.oauth2.jwt.Jwt;
import org.springframework.web.bind.annotation.*;

import static com.retailos.assistant.AssistantModels.*;

@RestController
@RequestMapping("/api/v1/ai")
@SecurityRequirement(name = "bearerAuth")
public class AssistantController {
    private final AssistantService assistant;

    AssistantController(AssistantService assistant) {
        this.assistant = assistant;
    }

    @PostMapping("/insights")
    public ResponseEntity<Response> insights(@AuthenticationPrincipal Jwt jwt, @Valid @RequestBody Request request) {
        long store = ((Number) jwt.getClaim("store_id")).longValue();
        return ResponseEntity.ok().cacheControl(CacheControl.noStore())
            .body(assistant.insights(store, Long.parseLong(jwt.getSubject()), request));
    }
}
