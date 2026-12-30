package com.retailos.purchase;

import java.net.URI;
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

import static com.retailos.purchase.PurchaseModels.*;

@RestController
@RequestMapping("/api/v1")
@SecurityRequirement(name = "bearerAuth")
public class PurchaseController {
    private final PurchaseService service;

    PurchaseController(PurchaseService service) {
        this.service = service;
    }

    @GetMapping("/suppliers")
    public Page<Supplier> suppliers(@AuthenticationPrincipal Jwt jwt,
                                    @RequestParam(defaultValue = "") @Size(max = 180) String search,
                                    @RequestParam(defaultValue = "false") boolean includeInactive,
                                    @RequestParam(defaultValue = "0") @Min(0) int page,
                                    @RequestParam(defaultValue = "20") @Min(1) @Max(100) int size) {
        return service.suppliers(store(jwt), search, includeInactive, page, size);
    }

    @GetMapping("/suppliers/{id}")
    public Supplier supplier(@AuthenticationPrincipal Jwt jwt, @PathVariable @Positive long id) {
        return service.supplier(store(jwt), id);
    }

    @PostMapping("/suppliers")
    public ResponseEntity<Supplier> createSupplier(@AuthenticationPrincipal Jwt jwt,
                                                   @Valid @RequestBody SupplierInput input) {
        Supplier supplier = service.createSupplier(store(jwt), actor(jwt), input);
        return ResponseEntity.created(URI.create("/api/v1/suppliers/" + supplier.id())).body(supplier);
    }

    @PutMapping("/suppliers/{id}")
    public Supplier updateSupplier(@AuthenticationPrincipal Jwt jwt, @PathVariable @Positive long id,
                                   @Valid @RequestBody SupplierInput input) {
        return service.updateSupplier(store(jwt), actor(jwt), id, input);
    }

    @DeleteMapping("/suppliers/{id}")
    @ResponseStatus(HttpStatus.NO_CONTENT)
    public void deactivateSupplier(@AuthenticationPrincipal Jwt jwt, @PathVariable @Positive long id) {
        service.deactivateSupplier(store(jwt), actor(jwt), id);
    }

    @GetMapping("/purchases")
    public Page<Order> orders(@AuthenticationPrincipal Jwt jwt, @RequestParam(required = false) @Positive Long supplierId,
                              @RequestParam(required = false) Status status,
                              @RequestParam(defaultValue = "0") @Min(0) int page,
                              @RequestParam(defaultValue = "20") @Min(1) @Max(100) int size) {
        return service.orders(store(jwt), supplierId, status, page, size);
    }

    @GetMapping("/purchases/{id}")
    public Details order(@AuthenticationPrincipal Jwt jwt, @PathVariable @Positive long id) {
        return service.details(store(jwt), id);
    }

    @PostMapping("/purchases")
    public ResponseEntity<Details> createOrder(@AuthenticationPrincipal Jwt jwt,
                                               @Valid @RequestBody OrderInput input) {
        Details details = service.createOrder(store(jwt), actor(jwt), input);
        return ResponseEntity.created(URI.create("/api/v1/purchases/" + details.order().id())).body(details);
    }

    @PutMapping("/purchases/{id}")
    public Details editDraft(@AuthenticationPrincipal Jwt jwt, @PathVariable @Positive long id,
                             @Valid @RequestBody OrderInput input) {
        return service.editDraft(store(jwt), actor(jwt), id, input);
    }

    @PostMapping("/purchases/{id}/place")
    public Details place(@AuthenticationPrincipal Jwt jwt, @PathVariable @Positive long id,
                         @Valid @RequestBody Version request) {
        return service.place(store(jwt), actor(jwt), id, request.version());
    }

    @PostMapping("/purchases/{id}/cancel")
    public Details cancel(@AuthenticationPrincipal Jwt jwt, @PathVariable @Positive long id,
                          @Valid @RequestBody Version request) {
        return service.cancel(store(jwt), actor(jwt), id, request.version());
    }

    @PostMapping("/purchases/{id}/receipts")
    public Details receive(@AuthenticationPrincipal Jwt jwt, @PathVariable @Positive long id,
                           @Valid @RequestBody Receipt request) {
        return service.receive(store(jwt), actor(jwt), id, request);
    }

    @ExceptionHandler(DuplicateKeyException.class)
    public ResponseEntity<ProblemDetail> duplicate() {
        return ResponseEntity.status(HttpStatus.CONFLICT).body(ProblemDetail.forStatusAndDetail(
            HttpStatus.CONFLICT, "Supplier code, GSTIN or purchase reference already exists"));
    }

    private static long store(Jwt jwt) {
        return ((Number) jwt.getClaim("store_id")).longValue();
    }

    private static long actor(Jwt jwt) {
        return Long.parseLong(jwt.getSubject());
    }
}
