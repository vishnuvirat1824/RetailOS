package com.retailos.billing;

import java.net.URI;
import io.swagger.v3.oas.annotations.security.SecurityRequirement;
import jakarta.validation.Valid;
import jakarta.validation.constraints.*;
import org.springframework.http.*;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.security.oauth2.jwt.Jwt;
import org.springframework.web.bind.annotation.*;

import static com.retailos.billing.PaymentModels.*;

@RestController
@RequestMapping("/api/v1")
@SecurityRequirement(name = "bearerAuth")
public class BillingController {
    private final PaymentService payments;
    private final InvoiceService invoices;
    private final InvoicePdf pdf;

    BillingController(PaymentService payments, InvoiceService invoices, InvoicePdf pdf) {
        this.payments = payments;
        this.invoices = invoices;
        this.pdf = pdf;
    }

    @GetMapping("/payments")
    public Page payments(@AuthenticationPrincipal Jwt jwt, @RequestParam(required = false) @Positive Long orderId,
                         @RequestParam(defaultValue = "0") @Min(0) int page,
                         @RequestParam(defaultValue = "20") @Min(1) @Max(100) int size) {
        return payments.list(store(jwt), orderId, page, size);
    }

    @GetMapping("/payments/{id}")
    public Details payment(@AuthenticationPrincipal Jwt jwt, @PathVariable @Positive long id) {
        return payments.details(store(jwt), id);
    }

    @PostMapping("/payments/{id}/refunds")
    public ResponseEntity<Refund> refund(@AuthenticationPrincipal Jwt jwt, @PathVariable @Positive long id,
        @RequestHeader("Idempotency-Key") @Pattern(regexp = "[A-Za-z0-9_-]{1,64}") String key,
        @Valid @RequestBody RefundInput input) {
        RefundResult result = payments.refund(store(jwt), actor(jwt), id, key, input);
        return result.replay() ? ResponseEntity.ok(result.refund())
            : ResponseEntity.status(HttpStatus.CREATED).body(result.refund());
    }

    @PostMapping("/orders/{id}/invoice")
    public ResponseEntity<Void> issue(@AuthenticationPrincipal Jwt jwt, @PathVariable @Positive long id) {
        invoices.issue(store(jwt), id, actor(jwt));
        return ResponseEntity.noContent().location(URI.create("/api/v1/orders/" + id + "/invoice")).build();
    }

    @GetMapping(value = "/orders/{id}/invoice", produces = MediaType.APPLICATION_PDF_VALUE)
    public ResponseEntity<byte[]> invoice(@AuthenticationPrincipal Jwt jwt, @PathVariable @Positive long id) {
        var roles = jwt.getClaimAsStringList("roles");
        Long owner = roles.contains("ADMIN") || roles.contains("MANAGER") ? null : actor(jwt);
        var data = invoices.find(store(jwt), id, owner);
        byte[] body = pdf.render(data);
        return ResponseEntity.ok().contentType(MediaType.APPLICATION_PDF).cacheControl(CacheControl.noStore())
            .header(HttpHeaders.CONTENT_DISPOSITION, ContentDisposition.attachment()
                .filename(data.invoice().number() + ".pdf").build().toString()).body(body);
    }

    private static long store(Jwt jwt) {
        return ((Number) jwt.getClaim("store_id")).longValue();
    }

    private static long actor(Jwt jwt) {
        return Long.parseLong(jwt.getSubject());
    }
}
