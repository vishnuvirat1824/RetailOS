const assert = require('node:assert/strict');
const path = require('node:path');
const { createRequire } = require('node:module');

const packages = process.env.RETAILOS_BROWSER_PACKAGES;
const { chromium } = packages ? createRequire(path.join(packages, 'retailos-test.cjs'))('playwright') : require('playwright');

async function main() {
  const browser = await chromium.launch({
    executablePath: process.env.RETAILOS_BROWSER_EXECUTABLE || undefined, headless: true,
    args: ['--no-first-run'],
  });
  try {
    const context = await browser.newContext({ baseURL: process.env.RETAILOS_TEST_URL, acceptDownloads: true });
    const page = await context.newPage();
    page.setDefaultTimeout(10000);
    const errors = [];
    page.on('pageerror', error => errors.push(error.message));
    await page.goto('/');
    await page.waitForURL(/\/login[.]html/);
    await page.getByLabel('Store code').fill(process.env.RETAILOS_TEST_STORE);
    await page.getByLabel('Username').fill('admin');
    await page.getByLabel('Password').fill(process.env.RETAILOS_TEST_PASSWORD);
    await page.getByRole('button', { name: 'Sign in', exact: true }).click();
    await page.waitForURL(/\/dashboard[.]html$/);
    await page.getByText('Recent orders', { exact: true }).waitFor();
    assert.equal(await page.evaluate(() => Object.keys(localStorage).length), 0);

    const screens = [
      ['dashboard', 'Overview', 'Revenue trend'], ['products', 'Products', 'Product catalogue'],
      ['categories', 'Categories', 'Category list'], ['inventory', 'Inventory', 'Stock balances'],
      ['suppliers', 'Suppliers', 'Supplier directory'], ['purchases', 'Purchases', 'Purchase history'],
      ['customers', 'Customers', 'Customer directory'], ['orders', 'Orders', 'Order history'],
      ['payments', 'Payments', 'Payment ledger'], ['invoices', 'Invoices', 'Order invoices'],
      ['analytics', 'Analytics', 'Sales by period'], ['notifications', 'Notifications', 'Inbox'],
      ['ai-assistant', 'Business assistant', 'Choose a report'], ['users', 'Users', 'Employee accounts'],
      ['settings', 'Settings', 'Store settings'],
    ];
    for (const [route, title, heading] of screens) {
      await page.goto(`/${route}.html`);
      await page.getByRole('heading', { level: 1, name: title, exact: true }).waitFor();
      await page.getByRole('heading', { name: heading, exact: true }).waitFor();
    }
    await page.getByLabel('Store name').fill('Browser Test Market');
    await page.getByRole('button', { name: 'Save settings', exact: true }).click();
    await page.locator('.alert-success').getByText('Settings saved.', { exact: true }).waitFor();

    await page.goto('/categories.html');
    await page.getByRole('button', { name: 'New category' }).click();
    const modal = page.getByRole('dialog');
    await modal.getByLabel('Category code').fill('BROWSE');
    await modal.getByLabel('Category name').fill('Browser category');
    await modal.getByRole('button', { name: 'Create', exact: true }).click();
    await page.getByRole('cell', { name: 'Browser category', exact: true }).waitFor();

    await page.goto('/customers.html');
    await page.getByRole('button', { name: 'Register customer' }).click();
    await modal.getByLabel('Customer name').fill('Browser customer');
    await modal.getByRole('button', { name: 'Create', exact: true }).click();
    await page.getByRole('cell', { name: 'Browser customer', exact: true }).waitFor();

    await page.goto('/suppliers.html');
    await page.getByRole('button', { name: 'New supplier' }).click();
    await modal.getByLabel('Supplier code').fill('BROWSER');
    await modal.getByLabel('Supplier name').fill('Browser supplier');
    await modal.getByRole('button', { name: 'Create', exact: true }).click();
    await page.getByRole('cell', { name: 'Browser supplier', exact: true }).waitFor();
    await page.goto('/purchases.html');
    await page.getByRole('button', { name: 'New purchase' }).click();
    await modal.getByLabel('Supplier', { exact: true }).selectOption({ label: 'Browser supplier' });
    await modal.getByLabel('Product', { exact: true }).selectOption({ label: 'Test Coffee (COFFEE)' });
    await modal.getByLabel('Quantity ordered').fill('3');
    await modal.getByLabel('Unit cost').fill('50');
    await modal.getByRole('button', { name: 'Save draft' }).click();
    await page.getByRole('cell', { name: 'DRAFT', exact: true }).waitFor();
    await page.getByRole('button', { name: 'Details', exact: true }).click();
    await modal.getByRole('button', { name: 'Place order' }).click();
    await page.getByRole('cell', { name: 'ORDERED', exact: true }).waitFor();
    await page.getByRole('button', { name: 'Details', exact: true }).click();
    await modal.getByRole('button', { name: 'Receive goods' }).click();
    await modal.last().getByLabel('Receive Test Coffee (COFFEE)', { exact: true }).fill('3');
    await modal.last().getByRole('button', { name: 'Record receipt' }).click();
    await page.getByRole('cell', { name: 'RECEIVED', exact: true }).waitFor();

    await page.goto('/pos.html');
    await page.getByRole('button', { name: 'Add', exact: true }).click();
    await page.getByLabel('Quantity for Test Coffee').fill('2');
    await page.getByRole('button', { name: 'Complete checkout' }).click();
    await page.locator('.alert-success a').click();
    await modal.getByRole('button', { name: 'Download invoice' }).waitFor();
    const pdf = page.waitForEvent('download');
    await modal.getByRole('button', { name: 'Download invoice' }).click();
    assert.match((await pdf).suggestedFilename(), /\.pdf$/);

    await page.goto('/payments.html');
    await page.getByRole('button', { name: 'Details', exact: true }).click();
    await modal.getByRole('button', { name: 'Record mock refund' }).click();
    await modal.last().getByLabel('Amount').fill('1');
    await modal.last().getByLabel('Reason').fill('Browser test adjustment');
    await modal.last().getByRole('button', { name: 'Confirm refund' }).click();
    await page.getByRole('cell', { name: 'PARTIALLY REFUNDED', exact: true }).waitFor();

    await page.goto('/analytics.html');
    await page.getByRole('heading', { name: 'Sales by period', exact: true }).waitFor();
    const excel = page.waitForEvent('download');
    await page.getByRole('button', { name: 'Download Excel' }).click();
    assert.match((await excel).suggestedFilename(), /\.xlsx$/);
    await page.waitForFunction(() => !!window.Chart?.getChart(document.querySelector('canvas')));
    await page.screenshot({ path: 'target/phase13-analytics.png', fullPage: false });

    await page.goto('/notifications.html');
    await page.getByText('Live', { exact: true }).waitFor();
    await page.getByText('Order completed', { exact: true }).waitFor();
    await page.getByRole('button', { name: 'Mark read', exact: true }).first().click();
    await page.getByRole('cell', { name: 'Read', exact: true }).waitFor();

    await page.goto('/ai-assistant.html');
    await page.getByRole('button', { name: 'Generate insights' }).click();
    await page.getByText('LOCAL SUMMARY', { exact: true }).waitFor();

    await page.goto('/users.html');
    await page.getByRole('button', { name: 'Register employee' }).click();
    await modal.getByLabel('First name').fill('Browser cashier');
    await modal.getByLabel('Username').fill('browser.cashier');
    await modal.getByLabel('Email').fill('cashier@example.invalid');
    await modal.getByLabel('Initial password').fill(process.env.RETAILOS_TEST_PASSWORD);
    await modal.getByRole('button', { name: 'Register employee' }).click();
    await page.getByRole('cell', { name: 'browser.cashier', exact: true }).waitFor();

    await page.setViewportSize({ width: 390, height: 844 });
    await page.goto('/dashboard.html');
    await page.getByRole('button', { name: 'Menu', exact: true }).click();
    await page.getByRole('link', { name: 'Point of sale', exact: false }).waitFor();
    assert.equal(await page.evaluate(() => document.documentElement.scrollWidth > innerWidth), false);
    await page.getByRole('button', { name: 'Sign out', exact: true }).click();
    await page.waitForURL(/\/login[.]html$/);
    await page.getByLabel('Store code').fill(process.env.RETAILOS_TEST_STORE);
    await page.getByLabel('Username').fill('browser.cashier');
    await page.getByLabel('Password').fill(process.env.RETAILOS_TEST_PASSWORD);
    const staffProfile = page.waitForRequest(request => request.url().endsWith('/api/v1/auth/me'));
    await page.getByRole('button', { name: 'Sign in', exact: true }).click();
    await page.waitForURL(/\/dashboard[.]html$/);
    await page.getByText('My orders', { exact: true }).waitFor();
    const staffAuthorization = (await (await staffProfile).allHeaders()).authorization;
    await page.goto('/settings.html');
    await page.getByRole('alert').getByText('Your role does not have access to this page.').waitFor();
    const forbidden = await context.request.put('/api/v1/workspace/store', {
      data: {}, headers: { Authorization: staffAuthorization },
    });
    assert.equal(forbidden.status(), 403);
    assert.deepEqual(errors, []);
    await context.close();
    console.log('Frontend smoke passed: authenticated routes, settings, catalogue, customers, goods receipt, checkout, billing, Excel, inbox, registration and mobile.');
  } finally {
    await browser.close();
  }
}

main().catch(error => { console.error(error); process.exitCode = 1; });
