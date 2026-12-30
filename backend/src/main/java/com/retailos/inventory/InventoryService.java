package com.retailos.inventory;

import java.math.BigDecimal;
import java.time.Clock;
import java.time.Instant;
import com.retailos.notification.NotificationService;
import com.retailos.notification.NotificationService.Type;

import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Isolation;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.server.ResponseStatusException;

import static com.retailos.inventory.InventoryModels.*;

@Service
public class InventoryService {
    private static final BigDecimal MAX_QUANTITY = new BigDecimal("9999999999999999.999");
    private final InventoryRepository repository;
    private final Clock clock;
    private final NotificationService notifications;

    InventoryService(InventoryRepository repository, Clock clock, NotificationService notifications) {
        this.repository = repository;
        this.clock = clock;
        this.notifications = notifications;
    }

    Stock stock(long store, long product) {
        return repository.stock(store, product)
            .orElseThrow(() -> error(HttpStatus.NOT_FOUND, "Tracked product not found"));
    }

    @Transactional(readOnly = true)
    public Page<Stock> stocks(long store, boolean lowOnly, int page, int size) {
        return repository.stocks(store, lowOnly, page, size);
    }

    @Transactional(readOnly = true)
    public Page<Movement> movements(long store, long product, int page, int size) {
        if (!repository.ownsProduct(store, product)) {
            throw error(HttpStatus.NOT_FOUND, "Product not found");
        }
        return repository.movements(store, product, page, size);
    }

    @Transactional(isolation = Isolation.READ_COMMITTED)
    public Stock change(long store, long product, long user, Change command) {
        if (command.operation() != Operation.ADJUST && command.quantity().signum() == 0) {
            throw error(HttpStatus.BAD_REQUEST, "Add and reduce require a positive quantity");
        }
        LockedStock locked = lock(store, product, user);
        var before = locked.balance();
        if (command.operation() == Operation.ADJUST && command.version() == null) {
            throw error(HttpStatus.BAD_REQUEST, "Version is required for an absolute adjustment");
        }
        if (command.version() != null && command.version() != before.version()) {
            throw error(HttpStatus.CONFLICT, "Stock changed. Reload before adjusting.");
        }
        BigDecimal after = switch (command.operation()) {
            case ADD -> before.onHand().add(command.quantity());
            case REDUCE -> before.onHand().subtract(command.quantity());
            case ADJUST -> command.quantity();
        };
        if (after.compareTo(before.reserved()) < 0) {
            throw error(HttpStatus.CONFLICT, "Insufficient available stock");
        }
        if (after.compareTo(MAX_QUANTITY) > 0) {
            throw error(HttpStatus.BAD_REQUEST, "Result exceeds the supported stock quantity");
        }
        if (after.compareTo(before.onHand()) != 0) {
            Instant now = clock.instant();
            repository.updateQuantity(store, product, after, now);
            repository.insertMovement(store, product, user, before, after, command.reason().strip(), now,
                after.compareTo(before.onHand()) > 0 ? "ADJUSTMENT_IN" : "ADJUSTMENT_OUT", null, null);
        }
        return finish(store, product, locked);
    }

    @Transactional(isolation = Isolation.READ_COMMITTED)
    public Stock reorderLevel(long store, long product, long user, BigDecimal threshold) {
        LockedStock locked = lock(store, product, user);
        if (threshold.compareTo(locked.balance().reorderLevel()) != 0) {
            repository.updateThreshold(store, product, threshold);
        }
        return finish(store, product, locked);
    }

    @Transactional(propagation = Propagation.MANDATORY)
    public void receivePurchase(long store, long product, long user, BigDecimal quantity, long purchaseId) {
        if (quantity.signum() <= 0 || quantity.scale() > 3 || purchaseId <= 0) {
            throw error(HttpStatus.BAD_REQUEST, "Invalid purchase receipt quantity or reference");
        }
        adjustLinkedStock(store, product, user, quantity, "Purchase receipt", "PURCHASE_RECEIPT", "PURCHASE", purchaseId);
    }

    @Transactional(propagation = Propagation.MANDATORY)
    public void deductSale(long store, long product, long user, BigDecimal quantity, long orderId) {
        adjustLinkedStock(store, product, user, quantity.negate(), "POS checkout", "SALE", "ORDER", orderId);
    }

    @Transactional(propagation = Propagation.MANDATORY)
    public void restoreCancelledSale(long store, long product, long user, BigDecimal quantity, long orderId) {
        adjustLinkedStock(store, product, user, quantity, "Order cancellation", "SALE_CANCELLATION", "ORDER", orderId);
    }

    private void adjustLinkedStock(long store, long product, long user, BigDecimal delta, String reason,
                                   String movementType, String referenceType, long referenceId) {
        boolean restoring = "SALE_CANCELLATION".equals(movementType);
        LockedStock locked = lock(store, product, user, restoring);
        BigDecimal after = locked.balance().onHand().add(delta);
        if (after.compareTo(locked.balance().reserved()) < 0) {
            throw error(HttpStatus.CONFLICT, "Insufficient available stock for product " + product);
        }
        if (after.compareTo(MAX_QUANTITY) > 0) {
            throw error(HttpStatus.BAD_REQUEST, "Result exceeds the supported stock quantity");
        }
        Instant now = clock.instant();
        repository.updateQuantity(store, product, after, now);
        repository.insertMovement(store, product, user, locked.balance(), after, reason, now,
            movementType, referenceType, referenceId);
        if (!restoring) {
            finish(store, product, locked);
        }
    }

    private LockedStock lock(long store, long product, long user) {
        return lock(store, product, user, false);
    }

    private LockedStock lock(long store, long product, long user, boolean restoring) {
        int threshold = repository.lockStore(store)
            .orElseThrow(() -> error(HttpStatus.FORBIDDEN, "Store is unavailable"));
        if (!repository.activeActor(store, user)) {
            throw error(HttpStatus.FORBIDDEN, "Active employee required");
        }
        boolean tracked = repository.lockProduct(store, product)
            .orElseThrow(() -> error(HttpStatus.NOT_FOUND, "Product not found"));
        if (!tracked && !restoring) {
            throw error(HttpStatus.CONFLICT, "Product must be active and track inventory");
        }
        var existing = repository.lockBalance(store, product);
        if (existing.isPresent()) {
            return new LockedStock(existing.get(), false);
        }
        if (restoring) {
            throw error(HttpStatus.CONFLICT, "Original stock balance is unavailable");
        }
        repository.initialize(store, product, BigDecimal.valueOf(threshold));
        return new LockedStock(repository.lockBalance(store, product).orElseThrow(), true);
    }

    private Stock finish(long store, long product, LockedStock locked) {
        Stock result = stock(store, product);
        if (result.lowStock() && (locked.initialized() || !locked.balance().low())) {
            notifications.publish(store, null, Type.LOW_STOCK, "Low stock",
                "%s (%s): %s available, reorder level %s".formatted(result.productName(), result.sku(),
                    result.availableQuantity(), result.reorderLevel()), "PRODUCT", product);
        }
        return result;
    }

    private static ResponseStatusException error(HttpStatus status, String message) {
        return new ResponseStatusException(status, message);
    }

    private record LockedStock(InventoryRepository.Balance balance, boolean initialized) {}
}
