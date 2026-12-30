package com.retailos.customer;

import java.time.Instant;
import java.util.Locale;
import java.util.UUID;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.server.ResponseStatusException;

import static com.retailos.customer.CustomerModels.*;

@Service
class CustomerService {
    private final CustomerRepository repository;

    CustomerService(CustomerRepository repository) {
        this.repository = repository;
    }

    @Transactional
    public Details register(long store, long actor, Registration input) {
        if (!repository.activeActor(store, actor)) {
            throw new ResponseStatusException(HttpStatus.FORBIDDEN, "Active store employee required");
        }
        var normalized = new Registration(input.name().strip(), phone(input.phone()),
            input.email() == null || input.email().isBlank() ? null : input.email().toLowerCase(Locale.ROOT),
            input.gstin() == null ? null : input.gstin().toUpperCase(Locale.ROOT), clean(input.addressLine1()),
            clean(input.addressLine2()), clean(input.city()), clean(input.state()), clean(input.postalCode()));
        long id = repository.insert(store, "CUS-" + UUID.randomUUID(), normalized);
        return details(store, id, false);
    }

    @Transactional(readOnly = true)
    public Page<Summary> search(long store, String query, int page, int size) {
        String term = query.strip();
        String compact = compactPhone(term);
        String phoneQuery = compact.matches("\\+?[0-9]+") ? compact : term;
        return repository.search(store, term, phoneQuery, page, size);
    }

    Details details(long store, long id, boolean includeInactive) {
        return repository.details(store, id, includeInactive)
            .orElseThrow(() -> new ResponseStatusException(HttpStatus.NOT_FOUND, "Customer not found"));
    }

    @Transactional(readOnly = true)
    public History history(long store, long customer, Instant from, Instant to, int page, int size) {
        details(store, customer, true);
        if (from != null && to != null && !from.isBefore(to)) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "From must precede to");
        }
        return repository.history(store, customer, from, to, page, size);
    }

    @Transactional(readOnly = true)
    public PurchaseDetails purchase(long store, long customer, long order) {
        details(store, customer, true);
        return repository.purchase(store, customer, order)
            .orElseThrow(() -> new ResponseStatusException(HttpStatus.NOT_FOUND, "Customer purchase not found"));
    }

    private static String phone(String value) {
        if (value == null || value.isBlank()) {
            return null;
        }
        String normalized = compactPhone(value);
        if (!normalized.matches("\\+?[0-9]{7,15}")) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "Phone must contain 7 to 15 digits");
        }
        return normalized;
    }

    private static String compactPhone(String value) {
        return value.replaceAll("[ ().-]", "");
    }

    private static String clean(String value) {
        return value == null || value.isBlank() ? null : value.strip();
    }
}
