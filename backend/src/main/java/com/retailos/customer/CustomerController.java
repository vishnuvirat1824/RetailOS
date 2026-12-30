package com.retailos.customer;

import java.net.URI;
import java.time.Instant;

import io.swagger.v3.oas.annotations.security.SecurityRequirement;
import jakarta.validation.Valid;
import jakarta.validation.constraints.Max;
import jakarta.validation.constraints.Min;
import jakarta.validation.constraints.Positive;
import jakarta.validation.constraints.Size;
import org.springframework.dao.DuplicateKeyException;
import org.springframework.http.HttpStatus;
import org.springframework.http.ProblemDetail;
import org.springframework.http.ResponseEntity;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.security.oauth2.jwt.Jwt;
import org.springframework.web.bind.annotation.*;

import static com.retailos.customer.CustomerModels.*;

@RestController
@RequestMapping("/api/v1/customers")
@SecurityRequirement(name = "bearerAuth")
public class CustomerController {
    private final CustomerService service;

    CustomerController(CustomerService service) {
        this.service = service;
    }

    @PostMapping
    public ResponseEntity<Details> register(@AuthenticationPrincipal Jwt jwt, @Valid @RequestBody Registration input) {
        Details created = service.register(store(jwt), Long.parseLong(jwt.getSubject()), input);
        return ResponseEntity.created(URI.create("/api/v1/customers/" + created.id())).body(created);
    }

    @GetMapping
    public Page<Summary> search(@AuthenticationPrincipal Jwt jwt,
                                @RequestParam(defaultValue = "") @Size(max = 180) String search,
                                @RequestParam(defaultValue = "0") @Min(0) int page,
                                @RequestParam(defaultValue = "20") @Min(1) @Max(100) int size) {
        return service.search(store(jwt), search, page, size);
    }

    @GetMapping("/{id}")
    public Details details(@AuthenticationPrincipal Jwt jwt, @PathVariable @Positive long id) {
        var roles = jwt.getClaimAsStringList("roles");
        return service.details(store(jwt), id, roles.contains("ADMIN") || roles.contains("MANAGER"));
    }

    @GetMapping("/{id}/purchase-history")
    public History history(@AuthenticationPrincipal Jwt jwt, @PathVariable @Positive long id,
                           @RequestParam(required = false) Instant from, @RequestParam(required = false) Instant to,
                           @RequestParam(defaultValue = "0") @Min(0) int page,
                           @RequestParam(defaultValue = "20") @Min(1) @Max(100) int size) {
        return service.history(store(jwt), id, from, to, page, size);
    }

    @GetMapping("/{id}/purchase-history/{orderId}")
    public PurchaseDetails purchase(@AuthenticationPrincipal Jwt jwt, @PathVariable @Positive long id,
                                     @PathVariable @Positive long orderId) {
        return service.purchase(store(jwt), id, orderId);
    }

    @ExceptionHandler(DuplicateKeyException.class)
    public ResponseEntity<ProblemDetail> duplicate() {
        return ResponseEntity.status(HttpStatus.CONFLICT).body(ProblemDetail.forStatusAndDetail(
            HttpStatus.CONFLICT, "Customer phone or email already exists in this store"));
    }

    private static long store(Jwt jwt) {
        return ((Number) jwt.getClaim("store_id")).longValue();
    }
}
