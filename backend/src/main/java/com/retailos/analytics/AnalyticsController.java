package com.retailos.analytics;

import java.time.LocalDate;

import com.retailos.inventory.InventoryModels;
import com.retailos.inventory.InventoryService;
import io.swagger.v3.oas.annotations.security.SecurityRequirement;
import jakarta.validation.constraints.Max;
import jakarta.validation.constraints.Min;
import org.springframework.format.annotation.DateTimeFormat;
import org.springframework.http.*;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.security.oauth2.jwt.Jwt;
import org.springframework.web.bind.annotation.*;

import static com.retailos.analytics.AnalyticsModels.*;

@RestController
@RequestMapping("/api/v1/analytics")
@SecurityRequirement(name = "bearerAuth")
public class AnalyticsController {
    private static final String XLSX = "application/vnd.openxmlformats-officedocument.spreadsheetml.sheet";
    private final AnalyticsService analytics;
    private final AnalyticsExcel excel;
    private final InventoryService inventory;

    AnalyticsController(AnalyticsService analytics, AnalyticsExcel excel, InventoryService inventory) {
        this.analytics = analytics;
        this.excel = excel;
        this.inventory = inventory;
    }

    @GetMapping("/sales")
    public Report report(@AuthenticationPrincipal Jwt jwt,
        @RequestParam(required = false) @DateTimeFormat(iso = DateTimeFormat.ISO.DATE) LocalDate from,
        @RequestParam(required = false) @DateTimeFormat(iso = DateTimeFormat.ISO.DATE) LocalDate to,
        @RequestParam(defaultValue = "DAY") GroupBy groupBy,
        @RequestParam(defaultValue = "10") @Min(1) @Max(100) int topLimit) {
        return analytics.report(store(jwt), from, to, groupBy, topLimit);
    }

    @GetMapping(value = "/sales/export", produces = XLSX)
    public ResponseEntity<byte[]> export(@AuthenticationPrincipal Jwt jwt,
        @RequestParam(required = false) @DateTimeFormat(iso = DateTimeFormat.ISO.DATE) LocalDate from,
        @RequestParam(required = false) @DateTimeFormat(iso = DateTimeFormat.ISO.DATE) LocalDate to,
        @RequestParam(defaultValue = "DAY") GroupBy groupBy,
        @RequestParam(defaultValue = "10") @Min(1) @Max(100) int topLimit) {
        var report = analytics.report(store(jwt), from, to, groupBy, topLimit);
        String name = "retailos-sales-" + report.from() + "-to-" + report.to() + ".xlsx";
        return ResponseEntity.ok().contentType(MediaType.parseMediaType(XLSX)).cacheControl(CacheControl.noStore())
            .header(HttpHeaders.CONTENT_DISPOSITION, ContentDisposition.attachment().filename(name).build().toString())
            .body(excel.export(report));
    }

    @GetMapping("/low-stock")
    public InventoryModels.Page<InventoryModels.Stock> lowStock(@AuthenticationPrincipal Jwt jwt,
        @RequestParam(defaultValue = "0") @Min(0) int page,
        @RequestParam(defaultValue = "20") @Min(1) @Max(100) int size) {
        return inventory.stocks(store(jwt), true, page, size);
    }

    private static long store(Jwt jwt) {
        return ((Number) jwt.getClaim("store_id")).longValue();
    }
}
