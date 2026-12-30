package com.retailos.inventory;

import io.swagger.v3.oas.annotations.security.SecurityRequirement;
import jakarta.validation.Valid;
import jakarta.validation.constraints.Max;
import jakarta.validation.constraints.Min;
import jakarta.validation.constraints.Positive;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.security.oauth2.jwt.Jwt;
import org.springframework.web.bind.annotation.*;

import static com.retailos.inventory.InventoryModels.*;

@RestController
@RequestMapping("/api/v1/inventory")
@SecurityRequirement(name = "bearerAuth")
public class InventoryController {
    private final InventoryService service;

    InventoryController(InventoryService service) {
        this.service = service;
    }

    @GetMapping
    public Page<Stock> stocks(@AuthenticationPrincipal Jwt jwt,
                             @RequestParam(defaultValue = "0") @Min(0) int page,
                             @RequestParam(defaultValue = "20") @Min(1) @Max(100) int size) {
        return service.stocks(store(jwt), false, page, size);
    }

    @GetMapping("/low-stock")
    public Page<Stock> lowStock(@AuthenticationPrincipal Jwt jwt,
                                @RequestParam(defaultValue = "0") @Min(0) int page,
                                @RequestParam(defaultValue = "20") @Min(1) @Max(100) int size) {
        return service.stocks(store(jwt), true, page, size);
    }

    @GetMapping("/{productId}")
    public Stock stock(@AuthenticationPrincipal Jwt jwt, @PathVariable @Positive long productId) {
        return service.stock(store(jwt), productId);
    }

    @GetMapping("/{productId}/movements")
    public Page<Movement> movements(@AuthenticationPrincipal Jwt jwt, @PathVariable @Positive long productId,
                                    @RequestParam(defaultValue = "0") @Min(0) int page,
                                    @RequestParam(defaultValue = "20") @Min(1) @Max(100) int size) {
        return service.movements(store(jwt), productId, page, size);
    }

    @PostMapping("/{productId}/movements")
    public Stock change(@AuthenticationPrincipal Jwt jwt, @PathVariable @Positive long productId,
                        @Valid @RequestBody Change command) {
        return service.change(store(jwt), productId, Long.parseLong(jwt.getSubject()), command);
    }

    @PutMapping("/{productId}/reorder-level")
    public Stock reorderLevel(@AuthenticationPrincipal Jwt jwt, @PathVariable @Positive long productId,
                              @Valid @RequestBody ReorderLevel command) {
        return service.reorderLevel(store(jwt), productId, Long.parseLong(jwt.getSubject()), command.reorderLevel());
    }

    private static long store(Jwt jwt) {
        return ((Number) jwt.getClaim("store_id")).longValue();
    }
}
