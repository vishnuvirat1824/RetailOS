package com.retailos.sale;

import java.net.URI;
import io.swagger.v3.oas.annotations.security.SecurityRequirement;
import jakarta.validation.Valid;
import jakarta.validation.constraints.*;
import org.springframework.http.ResponseEntity;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.security.oauth2.jwt.Jwt;
import org.springframework.web.bind.annotation.*;

import static com.retailos.sale.SaleModels.*;

@RestController
@RequestMapping("/api/v1")
@SecurityRequirement(name = "bearerAuth")
public class SaleController {
    private final SaleService service;

    SaleController(SaleService service) {
        this.service = service;
    }

    @PostMapping("/pos/checkout")
    public ResponseEntity<Details> checkout(@AuthenticationPrincipal Jwt jwt,
        @RequestHeader("Idempotency-Key") @Pattern(regexp = "[A-Za-z0-9_-]{1,64}") String key,
        @Valid @RequestBody Checkout request) {
        CheckoutResult result = service.checkout(store(jwt), actor(jwt), key, request);
        return result.replay() ? ResponseEntity.ok(result.details())
            : ResponseEntity.created(URI.create("/api/v1/orders/" + result.details().order().id())).body(result.details());
    }

    @GetMapping("/orders")
    public Page orders(@AuthenticationPrincipal Jwt jwt,
                       @RequestParam(defaultValue = "0") @Min(0) int page,
                       @RequestParam(defaultValue = "20") @Min(1) @Max(100) int size) {
        return service.orders(store(jwt), owner(jwt), page, size);
    }

    @GetMapping("/orders/{id}")
    public Details details(@AuthenticationPrincipal Jwt jwt, @PathVariable @Positive long id) {
        return service.details(store(jwt), id, owner(jwt));
    }

    @PostMapping("/orders/{id}/cancel")
    public Details cancel(@AuthenticationPrincipal Jwt jwt, @PathVariable @Positive long id,
                          @Valid @RequestBody Cancellation request) {
        return service.cancel(store(jwt), actor(jwt), id, request.reason());
    }

    private static long store(Jwt jwt) {
        return ((Number) jwt.getClaim("store_id")).longValue();
    }

    private static long actor(Jwt jwt) {
        return Long.parseLong(jwt.getSubject());
    }

    private static Long owner(Jwt jwt) {
        var roles = jwt.getClaimAsStringList("roles");
        return roles.contains("ADMIN") || roles.contains("MANAGER") ? null : actor(jwt);
    }
}
