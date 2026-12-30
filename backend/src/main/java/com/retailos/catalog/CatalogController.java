package com.retailos.catalog;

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
import org.springframework.web.server.ResponseStatusException;

import static com.retailos.catalog.CatalogModels.*;

@RestController
@RequestMapping("/api/v1")
@SecurityRequirement(name = "bearerAuth")
public class CatalogController {
    private final CatalogService service;

    CatalogController(CatalogService service) {
        this.service = service;
    }

    @GetMapping("/categories")
    public Page<Category> categories(@AuthenticationPrincipal Jwt jwt,
                                     @RequestParam(defaultValue = "") @Size(max = 180) String search,
                                     @RequestParam(defaultValue = "false") boolean includeInactive,
                                     @RequestParam(defaultValue = "0") @Min(0) int page,
                                     @RequestParam(defaultValue = "20") @Min(1) @Max(100) int size) {
        return service.categories(store(jwt), search, inactiveAccess(jwt, includeInactive), page, size);
    }

    @GetMapping("/categories/{id}")
    public Category category(@AuthenticationPrincipal Jwt jwt, @PathVariable @Positive long id) {
        return service.category(store(jwt), id, canManage(jwt));
    }

    @PostMapping("/categories")
    public ResponseEntity<Category> createCategory(@AuthenticationPrincipal Jwt jwt,
                                                    @Valid @RequestBody CategoryInput input) {
        Category result = service.createCategory(store(jwt), input);
        return ResponseEntity.created(URI.create("/api/v1/categories/" + result.id())).body(result);
    }

    @PutMapping("/categories/{id}")
    public Category updateCategory(@AuthenticationPrincipal Jwt jwt, @PathVariable @Positive long id,
                                   @Valid @RequestBody CategoryInput input) {
        return service.updateCategory(store(jwt), id, input);
    }

    @DeleteMapping("/categories/{id}")
    @ResponseStatus(HttpStatus.NO_CONTENT)
    public void deactivateCategory(@AuthenticationPrincipal Jwt jwt, @PathVariable @Positive long id) {
        service.deactivateCategory(store(jwt), id);
    }

    @GetMapping("/products")
    public Page<Product> products(@AuthenticationPrincipal Jwt jwt,
                                   @RequestParam(defaultValue = "") @Size(max = 180) String search,
                                   @RequestParam(required = false) @Positive Long categoryId,
                                   @RequestParam(defaultValue = "false") boolean includeInactive,
                                   @RequestParam(defaultValue = "0") @Min(0) int page,
                                   @RequestParam(defaultValue = "20") @Min(1) @Max(100) int size,
                                   @RequestParam(defaultValue = "name") String sort) {
        Page<Product> result = service.products(store(jwt), search, categoryId, inactiveAccess(jwt, includeInactive),
            page, size, sort);
        if (canManage(jwt)) {
            return result;
        }
        return new Page<>(result.items().stream().map(Product::withoutCost).toList(),
            result.page(), result.size(), result.total());
    }

    @GetMapping("/products/{id}")
    public Product product(@AuthenticationPrincipal Jwt jwt, @PathVariable @Positive long id) {
        boolean manager = canManage(jwt);
        Product product = service.product(store(jwt), id, manager);
        return manager ? product : product.withoutCost();
    }

    @PostMapping("/products")
    public ResponseEntity<Product> createProduct(@AuthenticationPrincipal Jwt jwt,
                                                  @Valid @RequestBody ProductInput input) {
        Product result = service.createProduct(store(jwt), input);
        return ResponseEntity.created(URI.create("/api/v1/products/" + result.id())).body(result);
    }

    @PutMapping("/products/{id}")
    public Product updateProduct(@AuthenticationPrincipal Jwt jwt, @PathVariable @Positive long id,
                                 @Valid @RequestBody ProductInput input) {
        return service.updateProduct(store(jwt), id, input);
    }

    @DeleteMapping("/products/{id}")
    @ResponseStatus(HttpStatus.NO_CONTENT)
    public void deactivateProduct(@AuthenticationPrincipal Jwt jwt, @PathVariable @Positive long id) {
        service.deactivateProduct(store(jwt), id);
    }

    @ExceptionHandler(DuplicateKeyException.class)
    public ResponseEntity<ProblemDetail> duplicate() {
        return ResponseEntity.status(HttpStatus.CONFLICT).body(ProblemDetail.forStatusAndDetail(
            HttpStatus.CONFLICT, "Category code, category name, SKU, or barcode already exists in this store"));
    }

    private static long store(Jwt jwt) {
        return ((Number) jwt.getClaim("store_id")).longValue();
    }

    private static boolean canManage(Jwt jwt) {
        var roles = jwt.getClaimAsStringList("roles");
        return roles.contains("ADMIN") || roles.contains("MANAGER");
    }

    private static boolean inactiveAccess(Jwt jwt, boolean requested) {
        if (requested && !canManage(jwt)) {
            throw new ResponseStatusException(HttpStatus.FORBIDDEN, "Inactive records require catalogue management access");
        }
        return requested;
    }
}
