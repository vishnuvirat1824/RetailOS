import { download, query, request } from './api.js';
import { actions, badge, button, dateTime, edit, form, h, heading, money, note, paged, panel, table, toast } from './ui.js';

const dates = [{ name: 'from', label: 'From', type: 'date' }, { name: 'to', label: 'Through', type: 'date' }];

function metrics(items) {
  return h('div', { class: 'metrics' }, items.map(([name, value]) =>
    h('div', { class: 'metric' }, h('span', {}, name), h('strong', {}, value))));
}

function salesMetrics(data) {
  return metrics([
    ['Orders', data.totals.orders], ['Net collected', money(data.totals.netCollected, data.currency)],
    ['Revenue excluding GST', money(data.totals.netRevenueExGst, data.currency)],
    ['Estimated gross profit', money(data.totals.estimatedGrossProfit, data.currency)],
  ]);
}

let chartLibrary;
function loadChart() {
  chartLibrary ??= new Promise((resolve, reject) => {
    const script = h('script', { src: '/webjars/chart.js/4.5.1/dist/chart.umd.js' });
    script.onload = () => resolve(window.Chart);
    script.onerror = reject;
    document.head.append(script);
  });
  return chartLibrary;
}

function trend(data) {
  const canvas = h('canvas', { role: 'img', 'aria-label': 'Net revenue excluding GST over the selected period' });
  const section = panel(heading('Revenue trend', `${data.from} through ${data.to} · ${data.timezone}`),
    h('div', { class: 'chart' }, canvas));
  let instance;
  loadChart().then(Chart => {
    if (!canvas.isConnected || !Chart) return;
    instance = new Chart(canvas, {
      type: 'line',
      data: { labels: data.trend.map(bucket => bucket.periodStart), datasets: [{
        label: `Net revenue (${data.currency})`, data: data.trend.map(bucket => bucket.totals.netRevenueExGst),
        backgroundColor: '#08786a22', borderColor: '#08786a', fill: true, tension: .22, pointRadius: 2,
      }] },
      options: { responsive: true, maintainAspectRatio: false, plugins: { legend: { display: false } },
        scales: { x: { grid: { display: false } }, y: { beginAtZero: true } } },
    });
  }).catch(() => {
    if (canvas.isConnected) canvas.parentElement.replaceChildren(note('Chart unavailable. The report table contains the same values.'));
  });
  return { node: section, destroy: () => instance?.destroy() };
}

function top(data) {
  return panel(heading('Top products by units sold'), table([
    ['Product', item => item.name], ['SKU', item => item.sku], ['Units', item => item.unitsSold],
    ['Booked sales ex. GST', item => money(item.bookedSalesExGst, data.currency)],
  ], data.topProducts, 'No products sold in this period.'));
}

async function dashboard({ main, manage, store }) {
  const recent = await request('/orders?size=5');
  const ledger = panel(heading('Recent orders'), table([
    ['Order', row => h('a', { href: `/orders.html?id=${row.id}` }, row.number)], ['Status', row => badge(row.status)],
    ['Date', row => dateTime(row.orderedAt)], ['Total', row => money(row.amounts.total, store.currency)],
  ], recent.items, 'No orders yet.'));
  if (!manage) {
    const [inventory, notices] = await Promise.all([request('/inventory?size=1'), request('/notifications?size=1')]);
    main.replaceChildren(metrics([['My orders', recent.total], ['Tracked products', inventory.total], ['Unread notifications', notices.unread]]),
      ledger, h('a', { href: '/pos.html', class: 'btn btn-primary' }, 'Open point of sale'));
    return;
  }
  const [sales, low] = await Promise.all([request('/analytics/sales'), request('/analytics/low-stock?size=5')]);
  main.replaceChildren(salesMetrics(sales), h('div', { class: 'split' }, trend(sales).node,
    panel(heading('Low stock', `${low.total} products at or below their reorder level`),
      table([['Product', row => row.productName], ['Available', row => row.availableQuantity],
        ['Reorder at', row => row.reorderLevel]], low.items, 'No low-stock products.'))), ledger);
}

async function analytics({ main }) {
  const result = h('div', { 'aria-live': 'polite' });
  let selected = {};
  let chart;
  const exportButton = button('Download Excel', () => download('/analytics/sales/export' + query(selected),
    'retailos-sales.xlsx'), 'primary');
  const controls = [...dates, { name: 'groupBy', label: 'Group by', options: [['DAY', 'Day'], ['MONTH', 'Month']] },
    { name: 'topLimit', label: 'Top products', type: 'number', min: 1, max: 100, step: 1, required: true }];
  async function render(criteria) {
    const data = await request('/analytics/sales' + query(criteria));
    selected = criteria;
    chart?.destroy();
    chart = trend(data);
    result.replaceChildren(salesMetrics(data), chart.node, panel(heading('Sales by period'), table([
      ['Period', item => item.periodStart], ['Orders', item => item.totals.orders],
      ['Net collected', item => money(item.totals.netCollected, data.currency)],
      ['Revenue ex. GST', item => money(item.totals.netRevenueExGst, data.currency)],
      ['Est. gross profit', item => money(item.totals.estimatedGrossProfit, data.currency)],
    ], data.trend), data.totals.ordersWithoutCost > 0 && note(`${data.totals.ordersWithoutCost} orders lack saved costs.`)), top(data));
  }
  main.replaceChildren(panel(h('div', { class: 'section-bar' }, heading('Report filters', 'Dates are inclusive in the store time zone.'), exportButton),
    form(controls, { topLimit: 10 }, 'Run report', render)), result);
  await render({});
}

async function notifications({ main }) {
  const view = paged({
    path: '/notifications', title: 'Inbox', filters: [
      { name: 'type', label: 'Type', options: [['', 'All types'], ...['LOW_STOCK', 'ORDER', 'PAYMENT', 'PURCHASE', 'SYSTEM'].map(type => [type, type.replaceAll('_', ' ')])] },
      { name: 'unreadOnly', label: 'Unread only', type: 'checkbox' },
    ],
    columns: [['Type', row => badge(row.type)], ['Notification', row => h('div', {}, h('strong', {}, row.title), note(row.message))],
      ['Received', row => dateTime(row.createdAt)], ['Status', row => row.readAt ? 'Read' : 'Unread'],
      ['Actions', row => actions(row.referenceType === 'ORDER' && h('a', { href: `/orders.html?id=${row.referenceId}`, class: 'btn btn-outline-secondary' }, 'Order'),
        !row.readAt && button('Mark read', async () => {
          await request(`/notifications/${row.id}/read`, { method: 'PUT' });
          dispatchEvent(new Event('retailos:notification-read'));
          await view.load();
        }))]],
  });
  main.replaceChildren(view.node);
  addEventListener('retailos:notice', () => void view.load());
  await view.load();
}

function assistant({ main }) {
  const result = h('div', { 'aria-live': 'polite' });
  const controls = [
    { name: 'topic', label: 'Report', options: [['BUSINESS_OVERVIEW', 'Business overview'],
      ['SALES_SUMMARY', 'Sales summary'], ['INVENTORY_INSIGHTS', 'Inventory insights']] }, ...dates,
  ];
  const editor = form(controls, {}, 'Generate insights', async body => {
    if (body.topic === 'INVENTORY_INSIGHTS') { delete body.from; delete body.to; }
    const data = await request('/ai/insights', { method: 'POST', body });
    result.replaceChildren(panel(heading('Summary'), h('p', {}, badge(data.source === 'GEMINI' ? 'GEMINI' : 'LOCAL SUMMARY')),
      h('p', { class: 'narrative' }, data.narrative),
      data.source === 'LOCAL' && note(data.providerStatus === 'NOT_CONFIGURED'
        ? 'Gemini is not configured. These figures come from your store reports.'
        : 'Gemini is temporarily unavailable. These figures come from your store reports.')),
    data.facts.sales && salesMetrics(data.facts.sales),
    data.facts.inventory && panel(heading('Current stock'), table([
      ['Product', row => row.name], ['SKU', row => row.sku], ['Available', row => row.available],
      ['Reorder level', row => row.reorderLevel],
    ], data.facts.inventory.lowStockExamples, 'No low-stock products.')));
  });
  const topic = editor.elements.namedItem('topic');
  topic.addEventListener('change', () => {
    for (const name of ['from', 'to']) editor.elements.namedItem(name).disabled = topic.value === 'INVENTORY_INSIGHTS';
  });
  main.replaceChildren(panel(heading('Choose a report', 'The assistant uses store analytics and current stock data.'), editor), result);
}

async function users({ main }) {
  const view = paged({
    path: '/workspace/users', title: 'Employee accounts',
    primary: load => button('Register employee', () => edit('Register employee', [
      { name: 'firstName', label: 'First name', required: true, maxlength: 100 },
      { name: 'username', label: 'Username', required: true, pattern: '[A-Za-z0-9_.-]{3,80}' },
      { name: 'email', label: 'Email', type: 'email', required: true, maxlength: 254 },
      { name: 'password', label: 'Initial password', type: 'password', autocomplete: 'new-password', minlength: 12,
        maxlength: 72, required: true },
      { name: 'role', label: 'Role', options: [['STAFF', 'Staff'], ['MANAGER', 'Manager']] },
    ], {}, 'Register employee', async body => {
      await request('/auth/register', { method: 'POST', body });
      toast('Employee registered.');
      await load();
    }), 'primary'),
    columns: [['Employee', row => row.firstName], ['Username', row => row.username], ['Email', row => row.email],
      ['Roles', row => row.roles], ['Status', row => badge(row.status)]],
  });
  main.replaceChildren(view.node);
  await view.load();
}

function settings({ main, store }) {
  const controls = [
    { name: 'name', label: 'Store name', required: true, maxlength: 150 },
    { name: 'timezone', label: 'Time zone', required: true, maxlength: 50, help: 'IANA time zone, for example Asia/Kolkata.' },
    { name: 'lowStockThreshold', label: 'Default reorder level', type: 'number', min: 0, step: 1, required: true,
      help: 'Applies to inventory that has not saved its own threshold.' },
    { name: 'taxInclusive', label: 'Catalogue prices include GST', type: 'checkbox' },
  ];
  let version = store.version;
  const saved = h('div', { 'aria-live': 'polite' });
  main.replaceChildren(panel(heading('Store settings', `${store.code} · ${store.currency}`), form(controls, store, 'Save settings', async body => {
    const result = await request('/workspace/store', { method: 'PUT', body: { ...body, version } });
    version = result.version;
    const label = document.querySelector('.topbar strong');
    if (label) label.textContent = result.name;
    saved.replaceChildren(h('p', { class: 'alert alert-success' }, 'Settings saved.'));
    toast('Store settings saved.');
  }), saved));
}

export const reportPages = { dashboard, analytics, notifications, 'ai-assistant': assistant, users, settings };
