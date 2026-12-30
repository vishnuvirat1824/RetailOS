import { ApiError, listen, login, logout, refresh, request } from './api.js';
import { actions, button, errorBox, form, h, loading, note, toast } from './ui.js';
import { stockPages } from './stock.js';
import { commercePages } from './commerce.js';
import { reportPages } from './reports.js';

const app = document.getElementById('app');
const page = document.body.dataset.page;
const groups = [
  ['Workspace', [['dashboard', 'Overview', '◈'], ['pos', 'Point of sale', '⊞'], ['orders', 'Orders', '▤'], ['notifications', 'Notifications', '◉']]],
  ['Catalogue', [['products', 'Products', '◇'], ['categories', 'Categories', '▦'], ['inventory', 'Inventory', '▥']]],
  ['Operations', [['customers', 'Customers', '◌'], ['suppliers', 'Suppliers', '↔', 'manage'], ['purchases', 'Purchases', '↓', 'manage'], ['payments', 'Payments', '¤', 'manage'], ['invoices', 'Invoices', '▧']]],
  ['Management', [['analytics', 'Analytics', '▥', 'manage'], ['ai-assistant', 'Business assistant', '✧', 'manage'], ['users', 'Users', '◉', 'admin'], ['settings', 'Settings', '⚙', 'admin']]],
];
const subtitles = {
  dashboard: 'Sales and operations across your store.',
  pos: 'Build a basket and complete a simulated checkout.',
  orders: 'Find completed orders, line items and cancellation details.',
  products: 'Manage the products available for sale.',
  categories: 'Organize your catalogue and category hierarchy.',
  inventory: 'Review stock levels and trace stock movements.',
  suppliers: 'Maintain supplier details and purchasing contacts.',
  purchases: 'Place purchase orders and receive stock.',
  customers: 'Register customers and find their details.',
  payments: 'Review simulated payments and process refunds.',
  invoices: 'Find an order and download its GST invoice.',
  analytics: 'Review sales trends, gross profit and top products.',
  notifications: 'Review order, payment and low-stock updates.',
  'ai-assistant': 'Summarize sales and current inventory using store reports.',
  users: 'Review staff accounts and register employees.',
  settings: 'Configure store identity, time zone and stock defaults.',
};
const brand = () => h('a', { class: 'brand', href: '/dashboard.html' }, h('span', { class: 'brand-mark' }, 'R'), 'RetailOS');
const renderers = { ...stockPages, ...commercePages, ...reportPages };

function signIn() {
  const fields = [
    { name: 'storeCode', label: 'Store code', required: true, maxlength: 50 },
    { name: 'username', label: 'Username', required: true, autocomplete: 'username', maxlength: 80 },
    { name: 'password', label: 'Password', type: 'password', required: true, autocomplete: 'current-password', maxlength: 72 },
  ];
  app.replaceChildren(h('div', { class: 'login-shell' },
    h('aside', { class: 'login-brand' }, brand(), h('div', {}, h('h1', {}, 'Your store, in order.'),
      h('p', {}, 'Run checkout, manage stock and see how your store is performing.'))),
    h('main', { class: 'login-area', id: 'main' }, h('section', { class: 'login-card panel' },
      h('h2', {}, 'Sign in'), note('Use your RetailOS store account.'),
      form(fields, { storeCode: 'MAIN' }, 'Sign in', async values => {
        try { await login(values); }
        catch (error) {
          if (error.status === 401) throw new ApiError(401, 'Check your store code, username and password.');
          throw error;
        }
        const target = new URLSearchParams(location.search).get('next');
        const known = groups.flatMap(([, list]) => list).some(([key]) => `/${key}.html` === target);
        location.replace(known ? target : '/dashboard.html');
      })))));
}

function shell(profile, store) {
  const admin = profile.roles.includes('ADMIN');
  const manage = admin || profile.roles.includes('MANAGER');
  const permitted = ([, , , gate]) => !gate || (gate === 'admin' ? admin : manage);
  const active = groups.flatMap(([, list]) => list).find(([key]) => key === page);
  const title = active?.[1] || 'Workspace';
  const sidebar = h('aside', { class: 'sidebar', id: 'navigation' }, brand(),
    h('nav', { 'aria-label': 'Main navigation' }, groups.map(([name, list]) => {
      const pages = list.filter(permitted);
      return pages.length > 0 && h('div', { class: 'nav-group' }, h('p', { class: 'nav-caption' }, name),
        pages.map(([key, label, icon]) => h('a', { href: `/${key}.html`, class: `nav-link${key === page ? ' active' : ''}`,
          'aria-current': key === page ? 'page' : null }, h('span', { class: 'nav-icon', 'aria-hidden': true }, icon), label)));
    })));
  const main = h('main', { class: 'content', id: 'main', tabindex: '-1' },
    h('header', { class: 'page-head' }, h('div', { class: 'context-label' }, store.code),
      h('h1', {}, title), h('p', { class: 'muted' }, subtitles[page])));
  const current = h('div', { id: 'page-content' }, loading());
  main.append(current);
  const count = h('a', { href: '/notifications.html' }, 'Notifications');
  const status = h('span', { class: 'status', role: 'status' }, 'Connecting');
  const menu = button('Menu', () => {
    menu.setAttribute('aria-expanded', String(layout.classList.toggle('menu-open')));
  });
  menu.classList.add('menu-toggle');
  menu.setAttribute('aria-controls', 'navigation');
  menu.setAttribute('aria-expanded', 'false');
  const layout = h('div', { class: 'shell' }, sidebar, h('div', { class: 'workspace' },
    h('header', { class: 'topbar' }, actions(menu, h('strong', {}, store.name)),
      actions(status, count, h('span', { class: 'identity' }, `${profile.username} · ${profile.roles.join(', ')}`),
        button('Sign out', async () => { await logout(); location.replace('/login.html'); }))), main),
    h('div', { id: 'toasts', 'aria-live': 'polite' }));
  app.replaceChildren(layout);

  const context = { admin, manage, store, profile, main: current };
  if (active && !permitted(active)) {
    current.replaceChildren(errorBox(new Error('Your role does not have access to this page.')));
  } else {
    const load = async () => {
      current.replaceChildren(loading());
      try { await renderers[page](context); }
      catch (error) { current.replaceChildren(errorBox(error), button('Retry', load)); }
    };
    void load();
  }

  let refreshingBadge = false;
  async function updateBadge() {
    if (refreshingBadge) return;
    refreshingBadge = true;
    try {
      const result = await request('/notifications?size=1');
      count.textContent = result.unread ? `Notifications (${result.unread})` : 'Notifications';
    } catch { count.textContent = 'Notifications'; }
    finally { refreshingBadge = false; }
  }
  const stream = new AbortController();
  addEventListener('pagehide', () => stream.abort(), { once: true });
  addEventListener('retailos:notification-read', updateBadge);
  void updateBadge();
  void listen(notice => {
    toast(notice.title);
    dispatchEvent(new CustomEvent('retailos:notice', { detail: notice }));
    void updateBadge();
  }, live => {
    status.textContent = live ? 'Live' : 'Reconnecting';
    status.classList.toggle('good', live);
  }, stream.signal);
}

async function boot() {
  if (page === 'login') return signIn();
  try {
    await refresh();
    if (page === 'index') return location.replace('/dashboard.html');
    const [profile, store] = await Promise.all([request('/auth/me'), request('/workspace/store')]);
    shell(profile, store);
  } catch (error) {
    if (error.status === 401 || error.status === 403) {
      location.replace(`/login.html?next=${encodeURIComponent(location.pathname)}`);
    } else {
      app.replaceChildren(h('main', { id: 'main', class: 'content' }, errorBox(error), button('Retry', boot)));
    }
  }
}

void boot();
addEventListener('pageshow', event => {
  if (event.persisted) location.reload();
});
