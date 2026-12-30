import { request, query } from './api.js';
import { actions, badge, button, dateTime, dialog, display, edit, form, h, heading, money, note, options, paged, panel, table, toast } from './ui.js';

const text = (name, label, maxlength, extra = {}) => ({ name, label, maxlength, ...extra });
const numeric = (name, label, step, extra = {}) => ({ name, label, type: 'number', min: 0, step, ...extra });
const search = { name: 'search', label: 'Search' };
const fieldsAddress = [
  text('addressLine1', 'Address line 1', 255), text('addressLine2', 'Address line 2', 255),
  text('city', 'City', 100), text('state', 'State', 100), text('postalCode', 'Postal code', 12),
];
const contact = [
  text('phone', 'Phone', 20, { type: 'tel' }), text('email', 'Email', 254, { type: 'email' }),
  text('gstin', 'GSTIN', 15, { pattern: '[A-Za-z0-9]{15}' }),
];
const activity = row => badge(row.active ? 'ACTIVE' : 'INACTIVE');
const managerFilter = (manage, fields) => manage ? [...fields, { name: 'includeInactive', label: 'Include inactive', type: 'checkbox' }] : fields;
const rowInfo = (label, value) => h('div', {}, h('dt', {}, label), h('dd', {}, display(value)));

function details(values) {
  return h('dl', { class: 'facts-grid' }, values.map(([label, value]) => rowInfo(label, value)));
}

function archive(label, path, load) {
  edit(`Deactivate ${label}`, [], {}, 'Deactivate', async () => {
    await request(path, { method: 'DELETE' });
    toast(`${label} deactivated.`);
    await load();
  });
}

function entityEditor(title, specs, endpoint, row, load) {
  edit(title, specs, row, row ? 'Save changes' : 'Create', async body => {
    await request(row ? `${endpoint}/${row.id}` : endpoint, { method: row ? 'PUT' : 'POST',
      body: row ? { ...body, version: row.version } : body });
    toast(row ? 'Changes saved.' : 'Record created.');
    await load();
  });
}

async function products({ main, manage, store }) {
  const categories = await options('/categories', row => row.name);
  const controls = [
    text('name', 'Product name', 180, { required: true }),
    { name: 'categoryId', label: 'Category', numeric: true, options: [['', 'Select category'], ...categories], required: true },
    text('sku', 'SKU (generated if blank)', 64, { pattern: '[A-Za-z0-9_-]{1,64}' }),
    text('barcode', 'Barcode', 64), text('brand', 'Brand', 120), text('unit', 'Unit', 20),
    text('hsnCode', 'HSN code', 20), numeric('purchasePrice', 'Purchase cost', '.0001'),
    numeric('sellingPrice', 'Selling price', '.0001', { required: true }),
    numeric('mrp', 'MRP', '.0001', { required: true }),
    numeric('gstRate', 'GST %', '.01', { max: 100 }),
    { name: 'description', label: 'Description', maxlength: 1000, type: 'textarea' },
    { name: 'trackInventory', label: 'Track inventory', type: 'checkbox' },
  ];
  let view;
  const create = () => edit('Create product', controls, { trackInventory: true, unit: 'PCS' }, 'Create product', async body => {
    await request('/products', { method: 'POST', body });
    toast('Product created.');
    await view.load();
  });
  view = paged({
    path: '/products', title: 'Product catalogue', hint: 'Search by name, SKU or barcode.',
    primary: manage ? () => button('New product', create, 'primary') : null,
    filters: managerFilter(manage, [search, { name: 'categoryId', label: 'Category', numeric: true,
      options: [['', 'All categories'], ...categories] }, { name: 'sort', label: 'Sort', options: [
      ['name', 'Name A–Z'], ['-name', 'Name Z–A'], ['price', 'Lowest price'], ['-price', 'Highest price'], ['sku', 'SKU'],
    ] }]),
    columns: [['Product', row => row.name], ['SKU', row => row.sku],
      ['Category', row => categories.find(([id]) => id === row.categoryId)?.[1] ?? row.categoryId],
      ['Price', row => money(row.sellingPrice, store.currency)], ['GST', row => `${row.gstRate}%`], ['Status', activity],
      ['Actions', row => actions(button('Details', async () => {
        const item = await request(`/products/${row.id}`);
        dialog(item.name, details([['SKU', item.sku], ['Barcode', item.barcode], ['Brand', item.brand], ['Unit', item.unit],
          ['HSN', item.hsnCode], ['Selling price', money(item.sellingPrice, store.currency)],
          ...(manage ? [['Purchase cost', money(item.purchasePrice, store.currency)]] : []), ['Description', item.description]]));
      }), manage && row.active && button('Edit', () => entityEditor('Edit product', controls, '/products', row, view.load)),
      manage && row.active && button('Deactivate', () => archive(row.name, `/products/${row.id}`, view.load)))],
    ],
  });
  main.replaceChildren(view.node);
  await view.load();
}

async function categories({ main, manage }) {
  const showEditor = async (row, load) => {
    const parents = await options('/categories', category => category.name);
    entityEditor(row ? 'Edit category' : 'Create category', [
      text('code', 'Category code', 50, { required: true, pattern: '[A-Za-z0-9_-]{1,50}' }),
      text('name', 'Category name', 120, { required: true }),
      { name: 'parentId', label: 'Parent category', numeric: true,
        options: [['', 'None'], ...parents.filter(([id]) => id !== row?.id)] },
      numeric('displayOrder', 'Display order', 1), { name: 'description', label: 'Description', type: 'textarea', maxlength: 500 },
    ], '/categories', row, load);
  };
  const view = paged({
    path: '/categories', title: 'Category list', filters: managerFilter(manage, [search]),
    primary: manage ? load => button('New category', () => showEditor(null, load), 'primary') : null,
    columns: [['Category', row => row.name], ['Code', row => row.code], ['Description', row => row.description],
      ['Display order', row => row.displayOrder], ['Status', activity],
      ...(manage ? [['Actions', row => row.active && actions(button('Edit', () => showEditor(row, view.load)),
        button('Deactivate', () => archive(row.name, `/categories/${row.id}`, view.load)))]] : [])],
  });
  main.replaceChildren(view.node);
  await view.load();
}

async function inventory({ main, manage }) {
  const view = paged({
    path: '/inventory', title: 'Stock balances', hint: 'Available stock excludes reserved units.',
    columns: [['Product', row => row.productName], ['SKU', row => row.sku], ['On hand', row => row.quantityOnHand],
      ['Reserved', row => row.reservedQuantity], ['Available', row => row.availableQuantity],
      ['Reorder level', row => row.reorderLevel], ['Stock', row => badge(row.lowStock ? 'LOW STOCK' : 'IN STOCK')],
      ...(manage ? [['Actions', row => actions(
        button('Move stock', async () => {
          const current = await request(`/inventory/${row.productId}`);
          edit(`Move stock for ${row.productName}`, [
            { name: 'operation', label: 'Operation', options: [['ADD', 'Add'], ['REDUCE', 'Reduce'], ['ADJUST', 'Set on-hand balance']] },
            numeric('quantity', 'Quantity', '.001', { required: true }),
            text('reason', 'Reason', 500, { required: true }),
          ], {}, 'Save movement', async payload => {
            await request(`/inventory/${row.productId}/movements`, { method: 'POST', body: {
              ...payload, ...(payload.operation === 'ADJUST' ? { version: current.version } : {}),
            } });
            toast('Stock saved.');
            await view.load();
          });
        }),
        button('Reorder level', () => edit('Set reorder level', [numeric('reorderLevel', 'Reorder level', '.001', { required: true })],
          row, 'Save', async body => {
            await request(`/inventory/${row.productId}/reorder-level`, { method: 'PUT', body });
            toast('Reorder level saved.');
            await view.load();
          })),
        button('History', () => {
          const history = paged({ path: `/inventory/${row.productId}/movements`, title: 'Stock movements',
            columns: [['Time', item => dateTime(item.occurredAt)], ['Type', item => badge(item.type)],
              ['Change', item => item.quantityChange], ['After', item => item.quantityAfter], ['Reason', item => item.reason]] });
          dialog(row.productName, history.node);
          return history.load();
        }))]] : [])],
  });
  main.replaceChildren(view.node);
  await view.load();
}

async function suppliers({ main }) {
  const controls = [
    text('code', 'Supplier code', 50, { required: true, pattern: '[A-Za-z0-9_-]{1,50}' }),
    text('name', 'Supplier name', 180, { required: true }),
    text('contactPerson', 'Contact person', 150), ...contact, ...fieldsAddress,
    numeric('paymentTermsDays', 'Payment terms (days)', 1),
  ];
  const view = paged({
    path: '/suppliers', title: 'Supplier directory', filters: managerFilter(true, [search]),
    primary: load => button('New supplier', () => entityEditor('Create supplier', controls, '/suppliers', null, load), 'primary'),
    columns: [['Supplier', row => row.name], ['Code', row => row.code], ['Contact', row => row.contactPerson],
      ['Phone', row => row.phone], ['Terms (days)', row => row.paymentTermsDays], ['Status', activity],
      ['Actions', row => actions(button('Details', async () => {
        const supplier = await request(`/suppliers/${row.id}`);
        dialog(supplier.name, details(controls.map(field => [field.label, supplier[field.name]])));
      }), row.active && button('Edit', () => entityEditor('Edit supplier', controls, '/suppliers', row, view.load)),
      row.active && button('Deactivate', () => archive(row.name, `/suppliers/${row.id}`, view.load)))]],
  });
  main.replaceChildren(view.node);
  await view.load();
}

async function customers({ main, manage, store }) {
  const controls = [text('name', 'Customer name', 180, { required: true }), ...contact, ...fieldsAddress];
  function history(customer) {
    const view = paged({ path: `/customers/${customer.id}/purchase-history`, title: 'Purchase history',
      columns: [['Order', row => row.orderNumber], ['Date', row => dateTime(row.orderedAt)], ['Status', row => badge(row.status)],
        ['Paid', row => money(row.paid, store.currency)], ['Refunded', row => money(row.refunded, store.currency)],
        ['View', row => button('Items', async () => {
          const result = await request(`/customers/${customer.id}/purchase-history/${row.orderId}`);
          dialog(row.orderNumber, table([['Item', item => item.name], ['SKU', item => item.sku],
            ['Qty', item => item.quantity], ['Total', item => money(item.lineTotal, store.currency)]], result.items));
        })]] });
    dialog(customer.name, view.node);
    return view.load();
  }
  const view = paged({
    path: '/customers', title: 'Customer directory', hint: 'Search by name, code, phone or email.', filters: [search],
    primary: load => button('Register customer', () => entityEditor('Register customer', controls, '/customers', null, load), 'primary'),
    columns: [['Customer', row => row.name], ['Code', row => row.code], ['Phone', row => row.phone], ['Email', row => row.email],
      ['Actions', row => actions(button('Details', async () => {
        const customer = await request(`/customers/${row.id}`);
        dialog(customer.name, details(controls.map(field => [field.label, customer[field.name]])));
      }), manage && button('Purchase history', () => history(row)))]],
  });
  main.replaceChildren(view.node);
  await view.load();
}

export const stockPages = { products, categories, inventory, suppliers, customers };
