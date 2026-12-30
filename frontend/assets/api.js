const ROOT = '/api/v1';
let accessToken;
let refreshing;

export class ApiError extends Error {
  constructor(status, message) {
    super(message);
    this.status = status;
  }
}

const messages = {
  400: 'Check the submitted fields and try again.',
  401: 'Sign in again to continue.',
  402: 'The simulated payment was declined.',
  403: 'Your account does not have access to this action.',
  404: 'This record was not found.',
  409: 'The record changed or conflicts with existing data. Review the current values and try again.',
};

async function failure(response) {
  const body = await response.json().catch(() => null);
  return new ApiError(response.status, body?.detail || messages[response.status] || `Request failed (${response.status}).`);
}

async function sessionAction(action, body) {
  const csrf = await fetch(`${ROOT}/auth/csrf`, { cache: 'no-store' });
  if (!csrf.ok) throw await failure(csrf);
  const { headerName, token } = await csrf.json();
  const response = await fetch(`${ROOT}/auth/${action}`, {
    method: 'POST', credentials: 'same-origin',
    keepalive: action === 'refresh',
    headers: { [headerName]: token, ...(body ? { 'Content-Type': 'application/json' } : {}) },
    body: body ? JSON.stringify(body) : undefined,
  });
  if (!response.ok) throw await failure(response);
  if (response.status !== 204) accessToken = (await response.json()).accessToken;
}

function locked(callback) {
  return navigator.locks ? navigator.locks.request('retailos-session', callback) : callback();
}

export function refresh() {
  refreshing ??= locked(() => sessionAction('refresh')).finally(() => { refreshing = undefined; });
  return refreshing;
}

export function login(body) {
  return locked(() => sessionAction('login', body));
}

export async function logout() {
  await locked(() => sessionAction('logout'));
  accessToken = undefined;
}

export async function request(path, { method = 'GET', body, headers, signal, raw = false } = {}) {
  const send = () => fetch(`${ROOT}${path}`, {
    method, signal, credentials: 'same-origin', cache: 'no-store',
    headers: {
      ...(accessToken ? { Authorization: `Bearer ${accessToken}` } : {}),
      ...(body === undefined ? {} : { 'Content-Type': 'application/json' }), ...headers,
    },
    body: body === undefined ? undefined : JSON.stringify(body),
  });
  const original = accessToken;
  let response = await send();
  if (response.status === 401) {
    try {
      if (original === accessToken) await refresh();
    } catch (error) {
      if (error.status === 401 || error.status === 403) {
        accessToken = undefined;
        location.replace('/login.html');
      }
      throw error;
    }
    response = await send();
  }
  if (!response.ok) throw await failure(response);
  if (raw) return response;
  return response.status === 204 ? null : response.json();
}

export function query(values) {
  const params = new URLSearchParams();
  for (const [key, value] of Object.entries(values)) {
    if (value !== '' && value !== null && value !== undefined) params.set(key, value);
  }
  const encoded = params.toString();
  return encoded ? `?${encoded}` : '';
}

export async function download(path, filename) {
  const response = await request(path, { raw: true });
  const url = URL.createObjectURL(await response.blob());
  const link = document.createElement('a');
  link.href = url;
  link.download = filename;
  link.click();
  setTimeout(() => URL.revokeObjectURL(url), 3000);
}

export async function listen(onNotice, onStatus, signal) {
  let cursor;
  while (!signal.aborted) {
    try {
      const response = await request('/notifications/stream', {
        headers: { Accept: 'text/event-stream', ...(cursor ? { 'Last-Event-ID': cursor } : {}) },
        signal, raw: true,
      });
      onStatus(true);
      let rest = '';
      const reader = response.body.pipeThrough(new TextDecoderStream()).getReader();
      try {
        while (!signal.aborted) {
          const { value, done } = await reader.read();
          if (done) break;
          rest += value;
          const frames = rest.split(/\r?\n\r?\n/);
          rest = frames.pop();
          for (const frame of frames) {
            let event, id;
            const parts = [];
            for (const line of frame.split(/\r?\n/)) {
              if (line.startsWith('event:')) event = line.slice(6).trim();
              if (line.startsWith('id:')) id = line.slice(3).trim();
              if (line.startsWith('data:')) parts.push(line.slice(5).trimStart());
            }
            if (event === 'ready') cursor ??= String(JSON.parse(parts.join('\n')).cursor);
            if (event === 'notification' && id && id !== cursor) {
              cursor = id;
              onNotice(JSON.parse(parts.join('\n')));
            }
          }
        }
      } finally {
        reader.releaseLock();
      }
    } catch (error) {
      if (signal.aborted || error.status === 401 || error.status === 403) break;
    }
    if (!signal.aborted) {
      onStatus(false);
      await new Promise(resolve => setTimeout(resolve, 1500));
    }
  }
}
