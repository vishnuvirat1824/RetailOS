const assert = require('node:assert/strict');
const { spawn } = require('node:child_process');
const { randomBytes } = require('node:crypto');
const { once } = require('node:events');
const path = require('node:path');

async function run() {
  const jar = process.argv[2];
  if (!jar) throw new Error('Usage: node deploy/smoke.cjs path-to-retailos.jar');
  const java = process.env.JAVA_HOME ? path.join(process.env.JAVA_HOME, 'bin', 'java') : 'java';
  const child = spawn(java, [
    '-jar', path.resolve(jar), '--spring.profiles.active=prod', '--server.port=0',
    '--server.address=127.0.0.1', '--retailos.auth.bootstrap-password=', '--retailos.gemini.api-key=',
  ], {
    env: { ...process.env, JWT_SECRET: randomBytes(32).toString('base64') },
    stdio: ['ignore', 'pipe', 'pipe'],
    windowsHide: true,
  });
  child.stderr.resume();
  const exit = once(child, 'exit').catch(() => []);
  try {
    const port = await new Promise((resolve, reject) => {
      const timer = setTimeout(() => reject(Error('Timed out starting the production jar. Check deployment configuration.')), 55000);
      let output = '';
      child.stdout.on('data', chunk => {
        output = (output + chunk).slice(-32000);
        const match = output.match(/Tomcat started on port (\d+)/);
        if (match) { clearTimeout(timer); resolve(Number(match[1])); }
      });
      child.once('error', error => { clearTimeout(timer); reject(error); });
      child.once('exit', code => { clearTimeout(timer); reject(Error(`Production jar exited (${code}). Check DB configuration.`)); });
    });
    const origin = `http://127.0.0.1:${port}`;
    const get = route => fetch(origin + route, { redirect: 'manual', signal: AbortSignal.timeout(10000) });
    const [health, db, app, css, docs, orders, csrf] = await Promise.all([
      '/api/v1/health', '/actuator/health', '/', '/webjars/bootstrap/5.3.8/css/bootstrap.min.css',
      '/v3/api-docs', '/api/v1/orders', '/api/v1/auth/csrf',
    ].map(get));
    assert.equal((await health.json()).phase, 'PHASE_15');
    assert.equal((await db.json()).status, 'UP');
    assert.match(await app.text(), /Loading RetailOS/);
    assert.equal(css.status, 200);
    assert.ok(!docs.ok, 'OpenAPI must be disabled in production');
    assert.equal(orders.status, 401);
    assert.equal(csrf.status, 200);
    const cookie = csrf.headers.get('set-cookie');
    assert.match(cookie, /;\s*Secure(?:;|$)/i);
    assert.match(cookie, /;\s*HttpOnly(?:;|$)/i);
    assert.match(cookie, /;\s*SameSite=Strict(?:;|$)/i);
    const { headerName, token } = await csrf.json();
    const headers = { Cookie: cookie.split(';', 1)[0] };
    const logout = requestHeaders => fetch(origin + '/api/v1/auth/logout', {
      method: 'POST', headers: requestHeaders, signal: AbortSignal.timeout(10000),
    });
    const rejected = await logout(headers);
    assert.ok([401, 403].includes(rejected.status), 'Logout must reject a missing CSRF header');
    const accepted = await logout({ ...headers, [headerName]: token });
    assert.equal(accepted.status, 204, 'Logout must accept a matching CSRF cookie and header');
    console.log('Production jar passed health, frontend, Swagger, anonymous access and CSRF checks.');
  } finally {
    if (child.exitCode === null) child.kill();
    await exit;
  }
}

run().catch(error => { console.error(error.message); process.exitCode = 1; });
