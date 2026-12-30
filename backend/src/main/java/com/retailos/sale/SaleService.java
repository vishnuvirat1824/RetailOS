package com.retailos.sale;

import java.math.BigDecimal;
import java.math.RoundingMode;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashSet;
import java.util.HashMap;
import java.util.HexFormat;
import java.util.List;

import com.retailos.inventory.InventoryService;
import com.retailos.billing.InvoiceService;
import com.retailos.notification.NotificationService;
import com.retailos.notification.NotificationService.Type;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Isolation;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.server.ResponseStatusException;

import static com.retailos.sale.SaleModels.*;

@Service
class SaleService {
    private static final BigDecimal MONEY_LIMIT = new BigDecimal("1000000000000000");
    private static final BigDecimal HUNDRED = BigDecimal.valueOf(100);
    private static final Amounts ZERO = new Amounts(BigDecimal.ZERO, BigDecimal.ZERO, BigDecimal.ZERO,
        BigDecimal.ZERO, BigDecimal.ZERO, BigDecimal.ZERO, BigDecimal.ZERO);
    private final SaleRepository repository;
    private final InventoryService inventory;
    private final InvoiceService invoices;
    private final NotificationService notifications;

    SaleService(SaleRepository repository, InventoryService inventory, InvoiceService invoices,
                NotificationService notifications) {
        this.repository = repository;
        this.inventory = inventory;
        this.invoices = invoices;
        this.notifications = notifications;
    }

    @Transactional(isolation = Isolation.READ_COMMITTED)
    public CheckoutResult checkout(long store, long actor, String key, Checkout request) {
        boolean inclusive = lockStoreAndActor(store, actor);
        List<LineInput> sorted = request.items().stream().sorted(Comparator.comparingLong(LineInput::productId)).toList();
        String fingerprint = fingerprint(request, sorted);
        var existing = repository.byKey(store, key);
        if (existing.isPresent()) {
            var replay = existing.get();
            if (replay.creator() != actor || !fingerprint.equals(replay.fingerprint())) {
                throw error(HttpStatus.CONFLICT, "Checkout key was already used");
            }
            return new CheckoutResult(details(store, replay.id(), null), true);
        }
        if (request.customerId() != null && !repository.activeCustomer(store, request.customerId())) {
            throw error(HttpStatus.BAD_REQUEST, "Customer must be active in your store");
        }

        var lines = new ArrayList<Line>();
        var tracked = new ArrayList<Line>();
        var products = new HashSet<Long>();
        var costs = new HashMap<Long, BigDecimal>();
        Amounts totals = ZERO;
        for (LineInput input : sorted) {
            if (!products.add(input.productId())) {
                throw error(HttpStatus.BAD_REQUEST, "Include each product once per checkout");
            }
            var product = repository.product(store, input.productId())
                .orElseThrow(() -> error(HttpStatus.BAD_REQUEST, "Product must be active in your store"));
            Line line = priceLine(product, input, request.taxMode(), inclusive);
            costs.put(product.id(), product.cost());
            lines.add(line);
            if (product.tracked()) {
                tracked.add(line);
            }
            totals = add(totals, line.amounts());
        }
        if (request.mockPayment() == MockPayment.DECLINE) {
            throw error(HttpStatus.PAYMENT_REQUIRED, "Mock payment declined");
        }
        long order = repository.insertOrder(store, actor, request.customerId(), key, fingerprint, totals);
        lines.forEach(line -> repository.insertLine(order, line, costs.get(line.productId())));
        if (totals.total().signum() > 0) {
            repository.recordPayment(store, order, actor, totals.total());
        }
        tracked.forEach(line -> inventory.deductSale(store, line.productId(), actor, line.quantity(), order));
        invoices.snapshot(store, order);
        notifications.publish(store, actor, Type.ORDER, "Order completed", "POS checkout completed.", "ORDER", order);
        if (totals.total().signum() > 0) {
            notifications.publish(store, actor, Type.PAYMENT, "Payment recorded", "Mock payment recorded.", "ORDER", order);
        }
        return new CheckoutResult(details(store, order, null), false);
    }

    @Transactional(readOnly = true)
    public Details details(long store, long id, Long owner) {
        return new Details(order(store, id, owner, false), repository.lines(id));
    }

    @Transactional(readOnly = true)
    public Page orders(long store, Long owner, int page, int size) {
        return repository.orders(store, owner, page, size);
    }

    @Transactional(isolation = Isolation.READ_COMMITTED)
    public Details cancel(long store, long actor, long id, String reason) {
        lockStoreAndActor(store, actor);
        Order order = order(store, id, null, true);
        if (!repository.isCheckout(store, id)) {
            throw error(HttpStatus.CONFLICT, "Order was not created through POS checkout");
        }
        if ("CANCELLED".equals(order.status())) {
            return details(store, id, null);
        }
        if (!"COMPLETED".equals(order.status()) || order.refunded().signum() != 0) {
            throw error(HttpStatus.CONFLICT, "Order cannot be cancelled in its current state");
        }
        var payment = repository.lockMockPayments(store, id);
        if (order.paid().signum() == 0 ? !payment.isEmpty()
            : payment.size() != 1 || payment.getFirst().amount().compareTo(order.paid()) != 0) {
            throw error(HttpStatus.CONFLICT, "Original mock payment is unavailable");
        }
        for (var sold : repository.stockSold(store, id)) {
            inventory.restoreCancelledSale(store, sold.product(), actor, sold.quantity(), id);
        }
        payment.forEach(value -> repository.refundPayment(store, id, actor, value, reason.strip()));
        repository.cancel(store, id, actor, reason.strip());
        notifications.publish(store, order.createdBy(), Type.ORDER, "Order cancelled", "POS order cancelled.", "ORDER", id);
        if (!payment.isEmpty()) {
            notifications.publish(store, order.createdBy(), Type.PAYMENT, "Payment refunded",
                "Mock payment reversed during cancellation.", "ORDER", id);
        }
        return details(store, id, null);
    }

    private boolean lockStoreAndActor(long store, long actor) {
        boolean inclusive = repository.lockStore(store)
            .orElseThrow(() -> error(HttpStatus.FORBIDDEN, "Store is unavailable"));
        if (!repository.activeActor(store, actor)) {
            throw error(HttpStatus.FORBIDDEN, "Active employee required");
        }
        return inclusive;
    }

    private Order order(long store, long id, Long owner, boolean lock) {
        return repository.order(store, id, owner, lock)
            .orElseThrow(() -> error(HttpStatus.NOT_FOUND, "Order not found"));
    }

    private static Line priceLine(SaleRepository.Product product, LineInput input, TaxMode mode, boolean inclusive) {
        BigDecimal gross = money(product.price().multiply(input.quantity()));
        BigDecimal discount = money(input.discount() == null ? BigDecimal.ZERO : input.discount());
        if (discount.compareTo(gross) > 0) {
            throw error(HttpStatus.BAD_REQUEST, "Discount exceeds line subtotal for product " + product.id());
        }
        BigDecimal net = gross.subtract(discount);
        BigDecimal divisor = inclusive ? HUNDRED.add(product.gst()) : HUNDRED;
        BigDecimal gst = money(net.multiply(product.gst()).divide(divisor, 4, RoundingMode.HALF_UP));
        BigDecimal taxable = inclusive ? net.subtract(gst) : net;
        BigDecimal cgst = mode == TaxMode.INTRA_STATE ? money(gst.divide(BigDecimal.valueOf(2))) : BigDecimal.ZERO;
        BigDecimal sgst = mode == TaxMode.INTRA_STATE ? gst.subtract(cgst) : BigDecimal.ZERO;
        BigDecimal igst = mode == TaxMode.INTER_STATE ? gst : BigDecimal.ZERO;
        var amounts = new Amounts(gross, discount, taxable, cgst, sgst, igst, money(taxable.add(gst)));
        return new Line(product.id(), product.sku(), product.name(), product.hsn(), input.quantity(),
            product.price(), product.mrp(), product.gst(), amounts);
    }

    private static Amounts add(Amounts left, Amounts right) {
        return new Amounts(money(left.subtotal().add(right.subtotal())), money(left.discount().add(right.discount())),
            money(left.taxable().add(right.taxable())), money(left.cgst().add(right.cgst())),
            money(left.sgst().add(right.sgst())), money(left.igst().add(right.igst())),
            money(left.total().add(right.total())));
    }

    private static BigDecimal money(BigDecimal value) {
        BigDecimal rounded = value.setScale(4, RoundingMode.HALF_UP);
        if (rounded.compareTo(MONEY_LIMIT) >= 0) {
            throw error(HttpStatus.BAD_REQUEST, "Order amount exceeds the supported range");
        }
        return rounded;
    }

    private static String fingerprint(Checkout request, List<LineInput> sorted) {
        var canonical = new StringBuilder().append(request.customerId()).append('|').append(request.taxMode())
            .append('|').append(request.mockPayment() == MockPayment.DECLINE);
        for (LineInput line : sorted) {
            canonical.append('|').append(line.productId()).append(':').append(line.quantity().stripTrailingZeros().toPlainString())
                .append(':').append((line.discount() == null ? BigDecimal.ZERO : line.discount()).stripTrailingZeros().toPlainString());
        }
        try {
            return HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256")
                .digest(canonical.toString().getBytes(StandardCharsets.UTF_8)));
        } catch (NoSuchAlgorithmException exception) {
            throw new IllegalStateException("SHA-256 unavailable", exception);
        }
    }

    private static ResponseStatusException error(HttpStatus status, String detail) {
        return new ResponseStatusException(status, detail);
    }
}
