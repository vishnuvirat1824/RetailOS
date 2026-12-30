import { download, request } from './api.js';
import { actions, badge, button, dateTime, dialog, edit, form, h, heading, input, money, note, options, paged, panel, table, toast } from './ui.js';

const taxMode = { name: 'taxMode', label: 'GST mode', options: [['INTRA_STATE', 'Intra-state (CGST + SGST)'], ['INTER_STATE', 'Inter-state (IGST)']] };
const num = (name, label, step, attributes = {}) => ({ name, label, type: 'number', min: 0, step, ...attributes });
const search = { name: 'search', label: 'Search by name, SKU or barcode' };
function formatDate(zone) {
  const parts = new Intl.DateTimeFormat('en-CA', {
    timeZone: zone, year: 'numeric', month: '2-digit', day: '2-digit',
  }).formatToParts(new Date());
  return ['year', 'month', 'day'].map(type => parts.find(part => part.type === type).value).join('-');
}

function retryKey() {
  let previous;
  let key;
  return payload => {
    const value = JSON.stringify(payload);
    if (previous !== value) {
      previous = value;
      key = crypto.randomUUID();
    }
    return { 'Idempotency-Key': key };
  };
}

async function pos({ main, store }) {
  const cart = new Map();
  const cartLines = h('div', { 'aria-live': 'polite' });
  const total = h('strong', {});
  const feedback = h('div', { 'aria-live': 'polite' });
  const key = retryKey();
  const customers = await options('/customers', row => `${row.name} (${row.code})`);
  const controls = [
    { name: 'customerId', label: 'Customer', numeric: true, options: [['', 'Walk-in'], ...customers] }, taxMode,
    { name: 'mockPayment', label: 'Simulated payment', options: [['APPROVE', 'Approve'], ['DECLINE', 'Decline']] },
  ];
  function updateTotal() {
    const amount = Array.from(cart.values()).reduce((sum, line) => sum + line.product.sellingPrice * line.quantity - line.discount, 0);
    total.textContent = money(amount, store.currency);
  }
  function showCart() {
    const rows = [...cart.values()];
    cartLines.replaceChildren(table([
      ['Item', line => line.product.name],
      ['Quantity', line => cartInput(line, 'quantity', 'Quantity', '.001', '.001')],
      ['Discount', line => cartInput(line, 'discount', 'Discount', '.0001', 0)],
      ['', line => button('Remove', () => { cart.delete(line.product.id); showCart(); })],
    ], rows, 'Add products from the catalogue to start a sale.'));
    updateTotal();
  }
  function cartInput(line, field, label, step, min) {
    return h('input', { type: 'number', min, step, required: true, class: 'form-control cart-qty',
      value: line[field], 'aria-label': `${label} for ${line.product.name}`,
      oninput: event => { line[field] = Number(event.currentTarget.value); updateTotal(); } });
  }
  const catalogue = paged({
    path: '/products', title: 'Find products', filters: [search],
    columns: [['Product', row => row.name], ['SKU', row => row.sku], ['Price', row => money(row.sellingPrice, store.currency)],
      ['Cart', row => button('Add', () => {
        const line = cart.get(row.id);
        if (line) line.quantity++;
        else cart.set(row.id, { product: row, quantity: 1, discount: 0 });
        showCart();
      }, 'primary')]],
  });
  const checkout = form(controls, {}, 'Complete checkout', async values => {
    if (!cart.size) throw new Error('Add at least one product.');
    for (const field of cartLines.querySelectorAll('input')) {
      if (!field.reportValidity()) throw new Error('Check the quantities and discounts in the basket.');
    }
    const body = { ...values, items: [...cart.values()].map(line => ({
      productId: line.product.id, quantity: line.quantity, discount: line.discount,
    })) };
    cartLines.inert = true;
    catalogue.node.inert = true;
    let data;
    try {
      data = await request('/pos/checkout', { method: 'POST', body, headers: key(body) });
    } finally {
      cartLines.inert = false;
      catalogue.node.inert = false;
    }
    cart.clear();
    showCart();
    feedback.replaceChildren(h('div', { class: 'alert alert-success' }, 'Checkout complete. ',
      h('a', { href: `/orders.html?id=${data.order.id}` }, data.order.number), ` · ${money(data.order.amounts.total, store.currency)}`));
    toast('Order completed.');
  });
  main.replaceChildren(h('div', { class: 'split' }, catalogue.node, panel(
    heading('Current basket'), cartLines, h('p', { class: 'section-bar mt-3' },
      store.taxInclusive ? 'Basket including GST' : 'Basket before GST', total),
    note('Final tax and totals are calculated by the checkout API.'), checkout, feedback)));
  showCart();
  await catalogue.load();
}

function orderDetail(ctx, row, reload) {
  return request(`/orders/${row.id}`).then(data => {
    const order = data.order;
    const box = dialog(order.number, h('div', {},
      h('p', {}, badge(order.status), `  ${dateTime(order.orderedAt)}`),
      table([['Item', item => item.name], ['SKU', item => item.sku], ['Quantity', item => item.quantity],
        ['Discount', item => money(item.amounts.discount, ctx.store.currency)],
        ['GST (%)', item => item.gstRate], ['Total', item => money(item.amounts.total, ctx.store.currency)]], data.items),
      h('p', { class: 'section-bar mt-3' }, 'Order total', h('strong', {}, money(order.amounts.total, ctx.store.currency))),
      order.cancellationReason && note(`Cancellation reason: ${order.cancellationReason}`),
      actions(button('Download invoice', () => download(`/orders/${order.id}/invoice`, `${order.number}.pdf`), 'primary'),
        ctx.manage && ['PAID', 'COMPLETED', 'PARTIALLY_REFUNDED', 'REFUNDED'].includes(order.status) &&
          button('Issue invoice', async () => {
            await request(`/orders/${order.id}/invoice`, { method: 'POST' });
            toast('Invoice available to download.');
          }),
        ctx.manage && order.status === 'COMPLETED' && button('Cancel order', () => edit('Cancel order',
          [{ name: 'reason', label: 'Cancellation reason', required: true, maxlength: 500 }], {}, 'Confirm cancellation',
          async body => {
            await request(`/orders/${order.id}/cancel`, { method: 'POST', body });
            box.close();
            toast('Order cancelled.');
            await reload();
          }), 'outline-danger'))));
  });
}

async function orders(ctx, invoicesOnly = false) {
  const { main, store } = ctx;
  const view = paged({
    path: '/orders', title: invoicesOnly ? 'Order invoices' : 'Order history',
    hint: invoicesOnly ? 'Download a GST invoice for an order.' : 'Orders are scoped to your store and role.',
    columns: [['Order', row => row.number], ['Date', row => dateTime(row.orderedAt)], ['Status', row => badge(row.status)],
      ['Total', row => money(row.amounts.total, store.currency)], ['Refunded', row => money(row.refunded, store.currency)],
      ['Actions', row => actions(button('Details', () => orderDetail(ctx, row, view.load)),
        invoicesOnly && button('Download PDF', () => download(`/orders/${row.id}/invoice`, `${row.number}.pdf`), 'primary'))]],
  });
  main.replaceChildren(view.node);
  const linkedId = new URLSearchParams(location.search).get('id');
  await view.load();
  if (linkedId && /^\d+$/.test(linkedId)) {
    try { await orderDetail(ctx, { id: linkedId }, view.load); }
    catch (error) { toast(error.message, 'error'); }
  }
}

async function payments({ main, store }) {
  const view = paged({
    path: '/payments', title: 'Payment ledger', hint: 'All payments are simulated.',
    filters: [num('orderId', 'Order ID', 1, { min: 1 })],
    columns: [['Payment', row => row.number], ['Order ID', row => row.orderId], ['Method', row => row.method],
      ['Status', row => badge(row.status)], ['Paid', row => money(row.amount, store.currency)], ['Date', row => dateTime(row.paidAt)],
      ['Actions', row => button('Details', () => show(row.id))]],
  });
  async function show(id) {
    const data = await request(`/payments/${id}`);
    const key = retryKey();
    const box = dialog(data.payment.number, h('div', {},
      h('p', {}, badge(data.payment.status), `  ${money(data.remaining, store.currency)} refundable`),
      heading('Refund history'), table([['Refund', row => row.number], ['Status', row => badge(row.status)],
        ['Amount', row => money(row.amount, store.currency)], ['Reason', row => row.reason]], data.refunds),
      data.remaining > 0 && button('Record mock refund', () => edit('Record refund', [
        num('amount', 'Amount', '.0001', { min: '.0001', max: data.remaining, required: true }),
        { name: 'reason', label: 'Reason', required: true, maxlength: 500 },
      ], {}, 'Confirm refund', async body => {
        await request(`/payments/${id}/refunds`, { method: 'POST', body, headers: key(body) });
        box.close();
        toast('Refund recorded.');
        await view.load();
      }), 'primary')));
  }
  main.replaceChildren(view.node);
  await view.load();
}

function purchaseDraft(suppliers, products, current, store, save) {
  const controls = [
    { name: 'supplierId', label: 'Supplier', required: true, numeric: true, options: [['', 'Select supplier'], ...suppliers] },
    { name: 'orderDate', label: 'Order date', type: 'date', required: true },
    { name: 'expectedDeliveryDate', label: 'Expected delivery', type: 'date' },
    { name: 'supplierInvoiceNumber', label: 'Supplier invoice reference', maxlength: 100 }, taxMode,
    { name: 'notes', label: 'Notes', type: 'textarea', maxlength: 1000 },
  ];
  const lines = h('div', { class: 'purchase-lines' });
  const fields = [
    { name: 'productId', label: 'Product', required: true, numeric: true, options: [['', 'Select product'], ...products] },
    num('quantity', 'Quantity ordered', '.001', { min: '.001', required: true }),
    num('unitCost', 'Unit cost', '.0001', { required: true }), num('discount', 'Line discount', '.0001'),
    num('gstRate', 'GST % override', '.01', { max: 100 }),
  ];
  function addLine(item = {}) {
    const group = h('div', { class: 'panel' }, h('div', { class: 'fields' },
      fields.map(field => input(field, field.name === 'quantity' ? item.quantityOrdered : item[field.name]))));
    group.append(button('Remove line', () => group.remove()));
    lines.append(group);
  }
  (current?.items.length ? current.items : [{}]).forEach(addLine);
  const order = current?.order;
  const box = dialog(order ? 'Edit purchase draft' : 'Create purchase draft', h('div', {}));
  const editor = form(controls, {
    orderDate: formatDate(store.timezone),
    ...order, taxMode: order?.totals.igst > 0 ? 'INTER_STATE' : 'INTRA_STATE',
  }, 'Save draft', async body => {
    const items = [...lines.children].map(group => {
      const fieldsByName = Object.fromEntries(fields.map(field => [field.name, group.querySelector(`[name="${field.name}"]`)]));
      for (const field of Object.values(fieldsByName)) if (!field.reportValidity()) throw new Error('Complete each purchase line.');
      return Object.fromEntries(Object.entries(fieldsByName).map(([name, field]) => [name, field.value === '' ? null : Number(field.value)]));
    });
    if (!items.length) throw new Error('Add at least one line.');
    await save({ ...body, items, ...(order ? { version: order.version } : {}) });
    box.close();
  });
  editor.insertBefore(h('section', {}, heading('Purchase items'), lines, button('Add line', () => addLine())), editor.lastChild);
  box.lastChild.append(editor);
}

async function purchases({ main, store }) {
  const [supplierChoices, products] = await Promise.all([
    options('/suppliers', row => row.name), options('/products', row => `${row.name} (${row.sku})`, {}, row => row.trackInventory),
  ]);
  const view = paged({
    path: '/purchases', title: 'Purchase history',
    filters: [
      { name: 'supplierId', label: 'Supplier', numeric: true, options: [['', 'All suppliers'], ...supplierChoices] },
      { name: 'status', label: 'Status', options: [['', 'All statuses'], ...['DRAFT', 'ORDERED', 'PARTIALLY_RECEIVED', 'RECEIVED', 'CANCELLED'].map(s => [s, s.replaceAll('_', ' ')])] },
    ],
    primary: load => button('New purchase', () => purchaseDraft(supplierChoices, products, null, store, async body => {
      await request('/purchases', { method: 'POST', body });
      toast('Purchase draft created.');
      await load();
    }), 'primary'),
    columns: [['Purchase', row => row.purchaseNumber], ['Supplier', row => row.supplierName], ['Date', row => row.orderDate],
      ['Status', row => badge(row.status)], ['Total', row => money(row.totals.total, store.currency)],
      ['Actions', row => button('Details', () => show(row.id))]],
  });
  async function show(id) {
    const data = await request(`/purchases/${id}`);
    const order = data.order;
    const box = dialog(order.purchaseNumber, h('div', {}, h('p', {}, order.supplierName, ' ', badge(order.status)),
      table([['Product', row => products.find(([value]) => value === row.productId)?.[1] ?? `Product #${row.productId}`],
        ['Ordered', row => row.quantityOrdered], ['Received', row => row.quantityReceived],
        ['Unit cost', row => money(row.unitCost, store.currency)], ['Total', row => money(row.lineTotal, store.currency)]], data.items),
      h('p', { class: 'mt-3' }, `Total: ${money(order.totals.total, store.currency)}`),
      actions(order.status === 'DRAFT' && button('Edit draft', () => purchaseDraft(supplierChoices, products, data, store, async body => {
        await request(`/purchases/${id}`, { method: 'PUT', body });
        box.close(); toast('Draft updated.'); await view.load();
      })), order.status === 'DRAFT' && button('Place order', () => change('place', box, order), 'primary'),
      ['DRAFT', 'ORDERED'].includes(order.status) && button('Cancel purchase', () => edit('Cancel purchase', [], {}, 'Confirm cancellation',
        () => change('cancel', box, order)), 'outline-danger'),
      ['ORDERED', 'PARTIALLY_RECEIVED'].includes(order.status) && button('Receive goods', () => {
        const remaining = data.items.filter(item => item.quantityReceived < item.quantityOrdered);
        edit('Receive goods', remaining.map(item => num(`p${item.productId}`,
          `Receive ${products.find(([value]) => value === item.productId)?.[1] ?? `product #${item.productId}`}`, '.001',
          { max: Number((item.quantityOrdered - item.quantityReceived).toFixed(3)) })), {}, 'Record receipt', async values => {
          const items = remaining.flatMap(item => values[`p${item.productId}`] > 0
            ? [{ productId: item.productId, quantity: values[`p${item.productId}`] }] : []);
          if (!items.length) throw new Error('Enter a quantity for at least one product.');
          await request(`/purchases/${id}/receipts`, { method: 'POST', body: { version: order.version, items } });
          box.close(); toast('Goods received.'); await view.load();
        });
      }, 'primary'))));
  }
  async function change(action, box, order) {
    await request(`/purchases/${order.id}/${action}`, { method: 'POST', body: { version: order.version } });
    box.close();
    toast(action === 'place' ? 'Purchase placed.' : 'Purchase cancelled.');
    await view.load();
  }
  main.replaceChildren(view.node);
  await view.load();
}

export const commercePages = { pos, orders, invoices: ctx => orders(ctx, true), payments, purchases };
