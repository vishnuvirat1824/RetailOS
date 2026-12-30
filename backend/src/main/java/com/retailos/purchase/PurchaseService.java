package com.retailos.purchase;

import java.math.BigDecimal;
import java.math.RoundingMode;
import java.time.Clock;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashMap;
import java.util.List;
import java.util.Locale;
import java.util.UUID;

import com.retailos.inventory.InventoryService;
import org.springframework.http.HttpStatus;
import org.springframework.jdbc.core.namedparam.MapSqlParameterSource;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Isolation;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.server.ResponseStatusException;

import static com.retailos.purchase.PurchaseModels.*;
import static com.retailos.purchase.PurchaseRepository.keys;

@Service
class PurchaseService {
    private static final BigDecimal MONEY_LIMIT = new BigDecimal("1000000000000000");
    private final PurchaseRepository repository;
    private final InventoryService inventory;
    private final Clock clock;

    PurchaseService(PurchaseRepository repository, InventoryService inventory, Clock clock) {
        this.repository = repository;
        this.inventory = inventory;
        this.clock = clock;
    }

    @Transactional(readOnly = true)
    public Page<Supplier> suppliers(long store, String search, boolean inactive, int page, int size) {
        return repository.suppliers(store, search, inactive, page, size);
    }

    Supplier supplier(long store, long id) {
        return supplier(store, id, false);
    }

    @Transactional(isolation = Isolation.READ_COMMITTED)
    public Supplier createSupplier(long store, long actor, SupplierInput input) {
        lockActor(store, actor);
        long id = repository.insert("""
            INSERT INTO suppliers (store_id, supplier_code, supplier_name, gstin, contact_person, email,
                phone, address_line_1, address_line_2, city, state_name, postal_code, payment_terms_days)
            VALUES (:store, :code, :name, :gstin, :contact, :email, :phone, :address1, :address2, :city,
                :state, :postal, :terms)
            """, supplierParams(store, 0, input));
        return supplier(store, id);
    }

    @Transactional(isolation = Isolation.READ_COMMITTED)
    public Supplier updateSupplier(long store, long actor, long id, SupplierInput input) {
        lockActor(store, actor);
        Supplier existing = supplier(store, id, true);
        checkVersion(input.version(), existing.version());
        if (!existing.active()) {
            throw conflict("Inactive supplier cannot be edited");
        }
        repository.update("""
            UPDATE suppliers SET supplier_code = :code, supplier_name = :name, gstin = :gstin,
                contact_person = :contact, email = :email, phone = :phone, address_line_1 = :address1,
                address_line_2 = :address2, city = :city, state_name = :state, postal_code = :postal,
                payment_terms_days = :terms, version = version + 1
            WHERE store_id = :store AND id = :id
            """, supplierParams(store, id, input));
        return supplier(store, id);
    }

    @Transactional(isolation = Isolation.READ_COMMITTED)
    public void deactivateSupplier(long store, long actor, long id) {
        lockActor(store, actor);
        supplier(store, id, true);
        repository.update("UPDATE suppliers SET active = FALSE, version = version + 1 WHERE store_id = :store AND id = :id AND active",
            keys(store, id));
    }

    @Transactional(readOnly = true)
    public Page<Order> orders(long store, Long supplier, Status status, int page, int size) {
        return repository.orders(store, supplier, status, page, size);
    }

    @Transactional(readOnly = true)
    public Details details(long store, long id) {
        return new Details(order(store, id, false), repository.items(id));
    }

    @Transactional(isolation = Isolation.READ_COMMITTED)
    public Details createOrder(long store, long actor, OrderInput input) {
        lockActor(store, actor);
        PreparedPurchase prepared = prepare(store, input);
        long id = repository.insert("""
            INSERT INTO purchases (store_id, supplier_id, purchase_number, supplier_invoice_number, order_date,
                expected_delivery_date, subtotal, discount_amount, taxable_amount, cgst_amount, sgst_amount,
                igst_amount, total_amount, notes, created_by)
            VALUES (:store, :supplier, :number, :invoice, :date, :delivery, :subtotal, :discount, :taxable,
                :cgst, :sgst, :igst, :total, :notes, :actor)
            """, orderParams(store, 0, input, prepared.totals())
            .addValue("number", "PO-" + UUID.randomUUID()).addValue("actor", actor));
        prepared.items().forEach(item -> repository.saveItem(id, item));
        return details(store, id);
    }

    @Transactional(isolation = Isolation.READ_COMMITTED)
    public Details editDraft(long store, long actor, long id, OrderInput input) {
        lockActor(store, actor);
        Order order = order(store, id, true);
        checkVersion(input.version(), order.version());
        if (order.status() != Status.DRAFT) {
            throw conflict("Only draft orders can be edited");
        }
        PreparedPurchase prepared = prepare(store, input);
        repository.update("""
            UPDATE purchases SET supplier_id = :supplier, supplier_invoice_number = :invoice, order_date = :date,
                expected_delivery_date = :delivery, subtotal = :subtotal, discount_amount = :discount,
                taxable_amount = :taxable, cgst_amount = :cgst, sgst_amount = :sgst, igst_amount = :igst,
                total_amount = :total, notes = :notes, version = version + 1
            WHERE store_id = :store AND id = :id
            """, orderParams(store, id, input, prepared.totals()));
        repository.update("DELETE FROM purchase_items WHERE purchase_id = :id", keys(store, id));
        prepared.items().forEach(item -> repository.saveItem(id, item));
        return details(store, id);
    }

    @Transactional(isolation = Isolation.READ_COMMITTED)
    public Details place(long store, long actor, long id, long version) {
        lockActor(store, actor);
        Order order = order(store, id, true);
        checkVersion(version, order.version());
        if (order.status() != Status.DRAFT) {
            throw conflict("Only draft orders can be placed");
        }
        ensureSupplier(store, order.supplierId());
        for (Item item : repository.items(id)) {
            productGst(store, item.productId());
        }
        repository.changeStatus(store, id, Status.ORDERED, null);
        return details(store, id);
    }

    @Transactional(isolation = Isolation.READ_COMMITTED)
    public Details cancel(long store, long actor, long id, long version) {
        lockActor(store, actor);
        Order order = order(store, id, true);
        checkVersion(version, order.version());
        if (order.status() != Status.DRAFT && order.status() != Status.ORDERED) {
            throw conflict("Order can only be cancelled before any goods are received");
        }
        repository.changeStatus(store, id, Status.CANCELLED, null);
        return details(store, id);
    }

    @Transactional(isolation = Isolation.READ_COMMITTED)
    public Details receive(long store, long actor, long id, Receipt receipt) {
        lockActor(store, actor);
        Order order = order(store, id, true);
        checkVersion(receipt.version(), order.version());
        if (order.status() != Status.ORDERED && order.status() != Status.PARTIALLY_RECEIVED) {
            throw conflict("Order must be placed and awaiting goods");
        }

        var remaining = new HashMap<Long, BigDecimal>();
        for (Item item : repository.items(id)) {
            remaining.put(item.productId(), item.quantityOrdered().subtract(item.quantityReceived()));
        }
        var received = new HashMap<Long, BigDecimal>();
        for (ReceiptLine line : receipt.items()) {
            if (received.putIfAbsent(line.productId(), line.quantity()) != null) {
                throw badRequest("A product can only appear once per receipt");
            }
            BigDecimal unreceived = remaining.get(line.productId());
            if (unreceived == null) {
                throw badRequest("Receipt product is not on this order");
            }
            if (line.quantity().compareTo(unreceived) > 0) {
                throw conflict("Receipt exceeds the remaining quantity for product " + line.productId());
            }
            remaining.put(line.productId(), unreceived.subtract(line.quantity()));
        }

        // Match the inventory lock order across multi-product receipts.
        received.keySet().stream().sorted().forEach(product -> {
            BigDecimal quantity = received.get(product);
            inventory.receivePurchase(store, product, actor, quantity, id);
            repository.receiveItem(id, product, quantity);
        });
        boolean complete = remaining.values().stream().allMatch(quantity -> quantity.signum() == 0);
        repository.changeStatus(store, id, complete ? Status.RECEIVED : Status.PARTIALLY_RECEIVED,
            complete ? clock.instant() : null);
        return details(store, id);
    }

    private PreparedPurchase prepare(long store, OrderInput input) {
        if (input.expectedDeliveryDate() != null && input.expectedDeliveryDate().isBefore(input.orderDate())) {
            throw badRequest("Expected delivery date cannot precede the order date");
        }
        ensureSupplier(store, input.supplierId());
        BigDecimal subtotal = BigDecimal.ZERO;
        BigDecimal discountTotal = BigDecimal.ZERO;
        BigDecimal taxTotal = BigDecimal.ZERO;
        BigDecimal cgst = BigDecimal.ZERO;
        List<Item> items = new ArrayList<>();
        var products = new java.util.HashSet<Long>();
        for (LineInput line : input.items().stream().sorted(Comparator.comparingLong(LineInput::productId)).toList()) {
            if (!products.add(line.productId())) {
                throw badRequest("A product can only appear once per purchase order");
            }
            BigDecimal productGst = productGst(store, line.productId());
            BigDecimal rate = line.gstRate() == null ? productGst : line.gstRate();
            BigDecimal gross = money(line.unitCost().multiply(line.quantity()));
            BigDecimal discount = line.discount() == null ? BigDecimal.ZERO : line.discount();
            if (discount.compareTo(gross) > 0) {
                throw badRequest("Line discount exceeds the line subtotal");
            }
            BigDecimal net = gross.subtract(discount);
            BigDecimal tax = money(net.multiply(rate).movePointLeft(2));
            items.add(new Item(line.productId(), line.quantity(), BigDecimal.ZERO, line.unitCost(),
                discount, rate, tax, money(net.add(tax))));
            subtotal = subtotal.add(gross);
            discountTotal = discountTotal.add(discount);
            taxTotal = taxTotal.add(tax);
            if (input.taxMode() == TaxMode.INTRA_STATE) {
                cgst = cgst.add(money(tax.divide(BigDecimal.valueOf(2))));
            }
        }
        BigDecimal taxable = subtotal.subtract(discountTotal);
        boolean intraState = input.taxMode() == TaxMode.INTRA_STATE;
        return new PreparedPurchase(items, new Totals(money(subtotal), discountTotal, taxable, cgst,
            intraState ? taxTotal.subtract(cgst) : BigDecimal.ZERO,
            intraState ? BigDecimal.ZERO : taxTotal, money(taxable.add(taxTotal))));
    }

    private void lockActor(long store, long actor) {
        if (!repository.lockStore(store) || !repository.lockActor(store, actor)) {
            throw new ResponseStatusException(HttpStatus.FORBIDDEN, "Active store employee required");
        }
    }

    private Supplier supplier(long store, long id, boolean lock) {
        return repository.supplier(store, id, lock)
            .orElseThrow(() -> new ResponseStatusException(HttpStatus.NOT_FOUND, "Supplier not found"));
    }

    private Order order(long store, long id, boolean lock) {
        return repository.order(store, id, lock)
            .orElseThrow(() -> new ResponseStatusException(HttpStatus.NOT_FOUND, "Purchase order not found"));
    }

    private void ensureSupplier(long store, long supplier) {
        if (!repository.activeSupplier(store, supplier)) {
            throw badRequest("Supplier must be active in your store");
        }
    }

    private BigDecimal productGst(long store, long product) {
        return repository.productGst(store, product)
            .orElseThrow(() -> badRequest("Product " + product + " must be active and stock-tracked in your store"));
    }

    private static void checkVersion(Long expected, long actual) {
        if (expected == null) {
            throw badRequest("Version is required");
        }
        if (expected != actual) {
            throw conflict("Record changed. Reload before retrying.");
        }
    }

    private static BigDecimal money(BigDecimal amount) {
        BigDecimal rounded = amount.setScale(4, RoundingMode.HALF_UP);
        if (rounded.compareTo(MONEY_LIMIT) >= 0) {
            throw badRequest("Purchase amount exceeds the supported range");
        }
        return rounded;
    }

    private static MapSqlParameterSource supplierParams(long store, long id, SupplierInput input) {
        return keys(store, id).addValue("code", input.code().toUpperCase(Locale.ROOT))
            .addValue("name", input.name().strip())
            .addValue("gstin", input.gstin() == null ? null : input.gstin().toUpperCase(Locale.ROOT))
            .addValue("contact", clean(input.contactPerson())).addValue("email", clean(input.email()))
            .addValue("phone", clean(input.phone())).addValue("address1", clean(input.addressLine1()))
            .addValue("address2", clean(input.addressLine2())).addValue("city", clean(input.city()))
            .addValue("state", clean(input.state())).addValue("postal", clean(input.postalCode()))
            .addValue("terms", input.paymentTermsDays() == null ? 0 : input.paymentTermsDays());
    }

    private static MapSqlParameterSource orderParams(long store, long id, OrderInput input, Totals totals) {
        return keys(store, id).addValue("supplier", input.supplierId()).addValue("invoice", clean(input.supplierInvoiceNumber()))
            .addValue("date", input.orderDate()).addValue("delivery", input.expectedDeliveryDate())
            .addValue("notes", clean(input.notes())).addValue("subtotal", totals.subtotal())
            .addValue("discount", totals.discount()).addValue("taxable", totals.taxable())
            .addValue("cgst", totals.cgst()).addValue("sgst", totals.sgst()).addValue("igst", totals.igst())
            .addValue("total", totals.total());
    }

    private static String clean(String value) {
        return value == null || value.isBlank() ? null : value.strip();
    }

    private static ResponseStatusException badRequest(String detail) {
        return new ResponseStatusException(HttpStatus.BAD_REQUEST, detail);
    }

    private static ResponseStatusException conflict(String detail) {
        return new ResponseStatusException(HttpStatus.CONFLICT, detail);
    }

    private record PreparedPurchase(List<Item> items, Totals totals) {}
}
