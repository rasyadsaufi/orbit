import { test } from 'node:test';
import assert from 'node:assert/strict';
import { timingSafeEqual } from 'node:crypto';
import worker from './orbit-ai-router.mjs';

test('consented Money and Notes queries hit only the expected mocked provider', async () => {
  crypto.subtle.timingSafeEqual = (a, b) => timingSafeEqual(Buffer.from(a), Buffer.from(b));
  const token = 'test-only-'.repeat(4);
  const env = { ORBIT_TOKEN: token, GEMINI_API_KEY: 'dummy-gemini', OPENAI_API_KEY: 'dummy-openai' };
  const originalFetch = globalThis.fetch;
  const calls = [];
  const cases = [
    ['money', 'generativelanguage.googleapis.com', { action: 'query_money', metric: 'expense' }],
    ['notes', 'generativelanguage.googleapis.com', { action: 'query_notes', metric: 'notes', text: 'sample' }],
  ];
  let fail = false;
  let currentCase = 0;
  globalThis.fetch = async (url, init) => {
    calls.push(new URL(url).hostname);
    if (fail) return new Response('private upstream response', { status: 429 });
    assert.equal(init.headers['x-goog-api-key'], 'dummy-gemini');
    const plan = JSON.stringify(cases[currentCase][2]);
    return Response.json({ candidates: [{ finishReason: 'STOP', content: { parts: [{ text: plan }] } }] });
  };
  try {
    const send = (module, consent) => worker.fetch(new Request('https://example.test/webhook/orbit-ai/v1/query', {
      method: 'POST',
      headers: { 'X-Orbit-Token': token, 'Content-Type': 'application/json' },
      body: JSON.stringify({ version: 1, module, cloud_consent: consent, operation: 'query', prompt: 'Synthetic QA question' }),
    }), env);
    assert.equal((await send('money', false)).status, 403);
    assert.equal((await send('gym', true)).status, 403);
    assert.deepEqual(calls, []);
    for (let i = 0; i < cases.length; i++) {
      currentCase = i;
      const [module, host, plan] = cases[i];
      const response = await send(module, true);
      assert.equal(response.status, 200);
      assert.deepEqual((await response.json()).proposal, plan);
      assert.equal(calls.at(-1), host);
    }
    fail = true;
    const failure = await send('notes', true);
    assert.equal(failure.status, 502);
    const error = await failure.json();
    assert.equal(error.module, 'notes');
    assert.equal(error.error.code, 'provider_error');
    assert.equal(error.error.upstream_status, 429);
    assert.equal(error.error.failure_stage, 'upstream_http_error');
    assert.doesNotMatch(JSON.stringify(error), /private upstream/);
    assert.deepEqual(calls, [cases[0][1], cases[1][1], cases[1][1]]);
  } finally {
    globalThis.fetch = originalFetch;
    delete crypto.subtle.timingSafeEqual;
  }
});

test('trims provider API key whitespace and separates fetch vs JSON parse errors', async () => {
  crypto.subtle.timingSafeEqual = (a, b) => timingSafeEqual(Buffer.from(a), Buffer.from(b));
  const token = 'test-only-'.repeat(4);
  const env = {
    ORBIT_TOKEN: token,
    GEMINI_API_KEY: '  dummy-provider-test-key \r\n',
    OPENAI_API_KEY: 'dummy-openai',
  };
  const originalFetch = globalThis.fetch;
  const sendMoney = () => worker.fetch(new Request('https://example.test/webhook/orbit-ai/v1/query', {
    method: 'POST',
    headers: { 'X-Orbit-Token': token, 'Content-Type': 'application/json' },
    body: JSON.stringify({ version: 1, module: 'money', cloud_consent: true, operation: 'query', prompt: 'Spent this month' }),
  }), env);

  try {
    // 1. Whitespace-trimmed key succeeds
    globalThis.fetch = async (_url, init) => {
      assert.equal(init.headers['x-goog-api-key'], 'dummy-provider-test-key');
      return Response.json({
        candidates: [{ finishReason: 'STOP', content: { parts: [{ text: JSON.stringify({ action: 'query_money', metric: 'expense' }) }] } }],
      });
    };
    const okRes = await sendMoney();
    assert.equal(okRes.status, 200);

    // 2. Fetch exception reports failure_stage = fetch_error
    globalThis.fetch = async () => {
      throw new TypeError('Simulated network error');
    };
    const fetchErrRes = await sendMoney();
    assert.equal(fetchErrRes.status, 502);
    const fetchErrBody = await fetchErrRes.json();
    assert.equal(fetchErrBody.error.code, 'provider_error');
    assert.equal(fetchErrBody.error.failure_stage, 'fetch_error');

    // 3. HTTP 200 with invalid JSON reports invalid_provider_response + json_parse_error
    globalThis.fetch = async () => new Response('not-valid-json', { status: 200 });
    const jsonErrRes = await sendMoney();
    assert.equal(jsonErrRes.status, 502);
    const jsonErrBody = await jsonErrRes.json();
    assert.equal(jsonErrBody.error.code, 'invalid_provider_response');
    assert.equal(jsonErrBody.error.failure_stage, 'json_parse_error');
  } finally {
    globalThis.fetch = originalFetch;
    delete crypto.subtle.timingSafeEqual;
  }
});
