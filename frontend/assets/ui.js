import { query, request } from './api.js';

export function h(tag, attrs = {}, ...children) {
  const node = document.createElement(tag);
  for (const [key, value] of Object.entries(attrs)) {
    if (key.startsWith('on') && typeof value === 'function') node.addEventListener(key.slice(2), value);
    else if (value != null && value !== false) node.setAttribute(key, value === true ? '' : String(value));
  }
  node.append(...children.flat(Infinity).filter(value => value != null && value !== false)
    .map(value => value instanceof Node ? value : String(value)));
  return node;
}

export const money = (value, currency = 'INR') => value == null ? '—' :
  new Intl.NumberFormat(undefined, { style: 'currency', currency, maximumFractionDigits: 4 }).format(value);
export const dateTime = value => value ? new Date(value).toLocaleString() : '—';
export const display = value => value == null || value === '' ? '—' : value;
export const badge = value => h('span', { class: `status ${['ACTIVE','COMPLETED','RECEIVED','SUCCESS','PAID'].includes(value) ? 'good' : ['FAILED','CANCELLED','LOW STOCK'].includes(value) ? 'warn' : ''}` }, String(value).replaceAll('_', ' '));
export const panel = (...children) => h('section', { class: 'panel' }, children);
export const heading = (title, hint) => h('div', { class: 'panel-heading' }, h('h2', {}, title), hint && h('p', {}, hint));
export const note = text => h('p', { class: 'muted small' }, text);
export const loading = () => h('div', { class: 'state', role: 'status' }, h('span', { class: 'spinner-border spinner-border-sm' }), ' Loading…');
export const empty = text => h('div', { class: 'state' }, text || 'No records match this view.');
export const errorBox = error => h('div', { class: 'alert alert-danger', role: 'alert' }, error.message || 'Something went wrong.');
export const actions = (...children) => h('div', { class: 'actions' }, children);

export function toast(message, type = 'success') {
  const notice = h('div', { class: `notice ${type}`, role: type === 'error' ? 'alert' : 'status' }, message);
  document.getElementById('toasts')?.append(notice);
  setTimeout(() => notice.remove(), 4500);
}

export function button(label, callback, variant = 'outline-secondary') {
  return h('button', { type: 'button', class: `btn btn-${variant}`, onclick: async event => {
    const target = event.currentTarget;
    target.disabled = true;
    try { await callback(event); } catch (error) { toast(error.message, 'error'); }
    finally { target.disabled = false; }
  } }, label);
}

export function table(columns, rows, emptyMessage) {
  if (!rows.length) return empty(emptyMessage);
  return h('div', { class: 'table-responsive' }, h('table', { class: 'table align-middle' },
    h('thead', {}, h('tr', {}, columns.map(([label]) => h('th', { scope: 'col' }, label)))),
    h('tbody', {}, rows.map(row => h('tr', {}, columns.map(([, render]) => h('td', {}, display(render(row)))))))));
}

export function input(spec, current) {
  const { name, label, type = 'text', options, help, ...attributes } = spec;
  const id = `input-${name}-${crypto.randomUUID()}`;
  let control;
  if (options) {
    control = h('select', { id, name, class: 'form-select', ...attributes },
      options.map(([value, text]) => h('option', { value }, text)));
    if (current != null) control.value = String(current);
  } else if (type === 'textarea') {
    control = h('textarea', { id, name, class: 'form-control', rows: 3, ...attributes }, current ?? '');
  } else {
    control = h('input', { id, name, type, class: type === 'checkbox' ? 'form-check-input' : 'form-control',
      ...attributes, ...(type === 'checkbox' ? { checked: Boolean(current) } : { value: current ?? '' }) });
  }
  return h('div', { class: `field ${type === 'checkbox' ? 'check-field' : ''}` },
    h('label', { for: id }, label), control, help && note(help));
}

export function readForm(form, specs) {
  const data = new FormData(form);
  return Object.fromEntries(specs.map(spec => {
    const value = data.get(spec.name);
    return [spec.name, spec.type === 'checkbox' ? data.has(spec.name)
      : value == null || value === '' ? null : spec.type === 'number' || spec.numeric ? Number(value) : value];
  }));
}

export function form(specs, values, label, submit) {
  const feedback = h('div', { 'aria-live': 'polite' });
  const save = h('button', { type: 'submit', class: 'btn btn-primary' }, label);
  let busy = false;
  const node = h('form', { onsubmit: async event => {
    event.preventDefault();
    if (busy) return;
    busy = true;
    save.disabled = true;
    feedback.replaceChildren(loading());
    try { await submit(readForm(node, specs)); feedback.replaceChildren(); }
    catch (error) { feedback.replaceChildren(errorBox(error)); }
    finally { busy = false; save.disabled = false; }
  } }, h('div', { class: 'fields' }, specs.map(spec => input(spec, values?.[spec.name]))), feedback,
    h('div', { class: 'form-actions' }, save));
  return node;
}

export function dialog(title, content) {
  const box = h('dialog', { class: 'dialog' });
  const id = `dialog-${crypto.randomUUID()}`;
  box.setAttribute('aria-labelledby', id);
  box.append(h('header', {}, h('h2', { id }, title), button('Close', () => box.close())), content);
  box.addEventListener('close', () => box.remove(), { once: true });
  document.body.append(box);
  box.showModal();
  return box;
}

export function edit(title, specs, values, label, save) {
  const box = dialog(title, form(specs, values, label, async payload => {
    await save(payload);
    box.close();
  }));
}

export function paged({ path, title, hint, columns, filters = [], defaults = {}, primary, emptyMessage }) {
  const result = h('div', { 'aria-live': 'polite' }, loading());
  let page = 0;
  let epoch = 0;
  let criteria = defaults;
  const size = 15;
  async function load() {
    const run = ++epoch;
    result.replaceChildren(loading());
    try {
      const data = await request(path + query({ ...criteria, page, size }));
      if (run !== epoch) return;
      if (page > 0 && data.items.length === 0) { page--; return load(); }
      const previous = button('Previous', () => { page--; return load(); });
      const next = button('Next', () => { page++; return load(); });
      previous.disabled = page === 0;
      next.disabled = (page + 1) * size >= data.total;
      result.replaceChildren(table(columns, data.items, emptyMessage), h('div', { class: 'pager' },
        `${data.total} ${data.total === 1 ? 'record' : 'records'}`, actions(previous, next)));
    } catch (error) {
      if (run === epoch) result.replaceChildren(errorBox(error), button('Retry', load));
    }
  }
  const toolbar = h('div', { class: 'section-bar' }, heading(title, hint), primary?.(load));
  const node = panel(toolbar, filters.length > 0 && form(filters, defaults, 'Apply filters', values => {
    criteria = values;
    page = 0;
    return load();
  }), result);
  return { node, load };
}

export async function options(path, label, extra = {}, include = () => true) {
  let page = 0;
  const values = [];
  while (true) {
    const result = await request(path + query({ ...extra, page, size: 100 }));
    values.push(...result.items.filter(include).map(row => [row.id ?? row.productId, label(row)]));
    if (!result.items.length || (page + 1) * 100 >= result.total) return values;
    page++;
  }
}
