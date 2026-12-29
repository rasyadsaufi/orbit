import { test } from 'node:test';
import assert from 'node:assert/strict';
import { timingSafeEqual } from 'node:crypto';
import worker from './orbit-ai-router.mjs';

test('authentication route only reads ORBIT_TOKEN and never calls a model', async () => {
  crypto.subtle.timingSafeEqual = (a, b) => timingSafeEqual(Buffer.from(a), Buffer.from(b));
  const token = 'test-only-'.repeat(4);
  const env = new Proxy({ ORBIT_TOKEN: token }, {
    get(target, key) {
      assert.equal(key, 'ORBIT_TOKEN');
      return target[key];
    },
  });
  const originalFetch = globalThis.fetch;
  globalThis.fetch = () => assert.fail('Tried to call a model');
  try {
    const url = 'https://example.test/webhook/orbit-ai/v1/auth';
    const call = (method, value, bindings = env) => worker.fetch(new Request(url, {
      method, headers: value ? { 'X-Orbit-Token': value } : undefined,
    }), bindings);
    const valid = await call('POST', token);
    assert.equal(valid.status, 200);
    assert.equal(valid.headers.get('cache-control'), 'no-store');
    assert.deepEqual(await valid.json(), { version: 1, ok: true, authenticated: true });
    assert.equal((await call('POST', 'incorrect')).status, 401);
    assert.equal((await call('POST')).status, 401);
    assert.equal((await call('GET', token)).status, 405);
    assert.equal((await call('POST', token, {})).status, 503);
    const query = new Request('https://example.test/webhook/orbit-ai/v1/query', { method: 'POST' });
    assert.equal((await worker.fetch(query, env)).status, 401);
  } finally {
    globalThis.fetch = originalFetch;
    delete crypto.subtle.timingSafeEqual;
  }
});
