const maxBodyBytes = 720 * 1024;
const queryPath = '/webhook/orbit-ai/v1/query';
const authPath = '/webhook/orbit-ai/v1/auth';
const encoder = new TextEncoder();

function errorResponse(status, code, message, context = {}) {
  const error = { code, message };
  if (typeof context.upstream_status === 'number') {
    error.upstream_status = context.upstream_status;
  }
  if (typeof context.failure_stage === 'string') {
    error.failure_stage = context.failure_stage;
  }
  return Response.json({
    version: 1,
    request_id: context.request_id ?? crypto.randomUUID(),
    ok: false,
    module: context.module ?? null,
    error,
  }, { status });
}

async function readBody(request) {
  const reader = request.body?.getReader();
  const decoder = new TextDecoder('utf-8', { fatal: true, ignoreBOM: false });
  let text = '';
  let bytes = 0;
  if (!reader) return null;
  while (true) {
    const { value, done } = await reader.read();
    if (done) return JSON.parse(text + decoder.decode());
    bytes += value.byteLength;
    if (bytes > maxBodyBytes) {
      await reader.cancel();
      throw new RangeError('Request body too large');
    }
    text += decoder.decode(value, { stream: true });
  }
}

async function authorized(request, token) {
  const supplied = request.headers.get('X-Orbit-Token');
  if (!supplied || supplied.length > 256) return false;
  const hashes = await Promise.all([supplied, token].map(value =>
    crypto.subtle.digest('SHA-256', encoder.encode(value))
  ));
  return crypto.subtle.timingSafeEqual(hashes[0], hashes[1]);
}

function prepareQuery(body, env) {
  const specs = {
    money: { metrics: ['expense', 'income', 'net', 'count', 'list'], fields: ['category', 'account'] },
    notes: { metrics: ['notes', 'events'], fields: ['text', 'channel'] },
    gym: { metrics: ['workouts', 'sets', 'max_weight', 'pr', 'volume', 'history'], fields: ['exercise'] },
  };
  const periods = ['today', 'yesterday', 'tomorrow', 'this_week', 'last_week', 'this_month', 'last_month', 'all_time'];
  let id = crypto.randomUUID();
  let moduleName = null;
  const fault = (status, code, message) =>
    Response.json({ version: 1, request_id: id, ok: false, module: moduleName, error: { code, message } }, { status });
  const plain = x => x !== null && typeof x === 'object' && !Array.isArray(x);
  if (!plain(body) || body.version !== 1 || typeof body.module !== 'string' || !Object.hasOwn(specs, body.module))
    return fault(400, 'invalid_request', 'Send a version 1 JSON object with a supported module.');
  moduleName = body.module;
  if (body.request_id !== undefined) {
    if (typeof body.request_id !== 'string' || !/^[a-zA-Z0-9_-]{1,64}$/.test(body.request_id))
      return fault(400, 'invalid_request', 'Invalid request identifier.');
    id = body.request_id;
  }
  if (
    Object.keys(body).some(k => !['version', 'request_id', 'module', 'operation', 'cloud_consent', 'prompt', 'today', 'image', 'image_consent'].includes(k)) ||
    body.operation !== 'query' || typeof body.prompt !== 'string' || !body.prompt.trim() || body.prompt.length > 1200
  )
    return fault(400, 'invalid_request', 'Only a bounded query or record request is accepted.');
  if (moduleName === 'gym') return fault(403, 'module_disabled', 'Gym cloud routing is disabled.');
  if (body.cloud_consent !== true) return fault(403, 'consent_required', 'Cloud processing requires explicit consent.');

  const today = (typeof body.today === 'string' && /^\d{4}-\d{2}-\d{2}$/.test(body.today))
    ? body.today
    : new Date().toISOString().slice(0, 10);

  let image = null;
  if (body.image !== undefined) {
    if (moduleName !== 'notes' || body.image_consent !== true)
      return fault(403, 'image_not_allowed', 'Only Notes accepts an explicitly approved image.');
    const x = body.image;
    if (
      !plain(x) || Object.keys(x).some(k => !['mime_type', 'base64'].includes(k)) ||
      !['image/png', 'image/jpeg'].includes(x.mime_type) || typeof x.base64 !== 'string' ||
      !x.base64.length || x.base64.length > 699052 || x.base64.length % 4 ||
      !/^[A-Za-z0-9+/]+={0,2}$/.test(x.base64) ||
      !(x.mime_type === 'image/png' ? x.base64.startsWith('iVBORw0KGgo') : x.base64.startsWith('/9j/')) ||
      (x.base64.length / 4) * 3 - (x.base64.endsWith('==') ? 2 : x.base64.endsWith('=') ? 1 : 0) > 524288
    )
      return fault(400, 'invalid_image', 'Use one inline PNG or JPEG of at most 512 KiB.');
    image = x.mime_type + ';base64,' + x.base64;
  }

  const model = env.GEMINI_MODEL || 'gemini-flash-lite-latest';
  if (!/^[a-zA-Z0-9_.-]{1,100}$/.test(model) || model.startsWith('REPLACE_'))
    return fault(503, 'provider_not_configured', 'The provider model is not configured.');

  const spec = specs[moduleName];
  const output = { request_id: id, module: moduleName, model };

  if (moduleName === 'notes') {
    const gemini = {
      action: { type: 'STRING', enum: ['query_notes', 'add_note', 'add_event', 'add_checklist', 'add_bring_list', 'none'] },
      metric: { type: 'STRING', nullable: true, enum: spec.metrics },
      period: { type: 'STRING', nullable: true, enum: periods },
      text: { type: 'STRING', nullable: true },
      channel: { type: 'STRING', nullable: true },
      body: { type: 'STRING', nullable: true },
      title: { type: 'STRING', nullable: true },
      date: { type: 'STRING', nullable: true },
      time: { type: 'STRING', nullable: true },
      location: { type: 'STRING', nullable: true },
      items: { type: 'ARRAY', nullable: true, items: { type: 'STRING' } },
    };
    const required = Object.keys(gemini);
    const instructions = `Classify this request into ONE Orbit Notes JSON plan. Today is ${today}. Dates "YYYY-MM-DD", times "HH:MM" 24h. Return null for unspecified fields. Use query_notes ONLY for questions (what/show/find/apa/cari/tunjuk). Use add_event for scheduled meetings/appointments, add_bring_list ONLY for bawak/bawa/bring/pack, add_checklist for shopping/todo/task lists, add_note for plain notes, and none if nothing applies.`;
    const parts = [{ text: body.prompt.trim() }];
    if (image) {
      const [mimeType, data] = image.split(';base64,');
      parts.push({ inlineData: { mimeType, data } });
    }
    output.body = {
      systemInstruction: { parts: [{ text: instructions }] },
      contents: [{ role: 'user', parts }],
      generationConfig: {
        responseMimeType: 'application/json',
        maxOutputTokens: 700,
        responseSchema: { type: 'OBJECT', properties: gemini, required },
      },
    };
  } else {
    const gemini = {
      action: { type: 'STRING', enum: ['query_money', 'add_expense', 'add_income', 'none'] },
      metric: { type: 'STRING', nullable: true, enum: spec.metrics },
      period: { type: 'STRING', nullable: true, enum: periods },
      amount: { type: 'NUMBER', nullable: true },
      description: { type: 'STRING', nullable: true },
      category: { type: 'STRING', nullable: true },
      account: { type: 'STRING', nullable: true },
      date: { type: 'STRING', nullable: true },
    };
    const required = Object.keys(gemini);
    const instructions = `Classify this request into ONE Orbit Money JSON plan. Today is ${today}. Dates "YYYY-MM-DD". Return null for unspecified fields. Use add_expense when the user spent/paid/bought/ate something with an amount (e.g. "aku makan nasi goreng rm 5" -> action:"add_expense", amount:5, description:"nasi goreng"). Use add_income when receiving salary/income. Use query_money ONLY for questions (how much/berapa/total/show/list/tunjuk). Use none if nothing applies.`;
    output.body = {
      systemInstruction: { parts: [{ text: instructions }] },
      contents: [{ role: 'user', parts: [{ text: body.prompt.trim() }] }],
      generationConfig: {
        responseMimeType: 'application/json',
        maxOutputTokens: 700,
        responseSchema: { type: 'OBJECT', properties: gemini, required },
      },
    };
  }
  return output;
}

function parseProposal(request, result) {
  const specs = {
    money: { metrics: ['expense', 'income', 'net', 'count', 'list'], fields: ['category', 'account'] },
    notes: { metrics: ['notes', 'events'], fields: ['text', 'channel'] },
    gym: { metrics: ['workouts', 'sets', 'max_weight', 'pr', 'volume', 'history'], fields: ['exercise'] },
  };
  const periods = ['today', 'yesterday', 'tomorrow', 'this_week', 'last_week', 'this_month', 'last_month', 'all_time'];
  const fail = (status, code, message) =>
    Response.json({ version: 1, request_id: request.request_id, ok: false, module: request.module, error: { code, message } }, { status });
  const array = value => Array.isArray(value) ? value : [];
  const candidate = result.candidates?.[0];
  if (candidate?.finishReason !== 'STOP') return fail(502, 'invalid_provider_response', 'The provider did not return a completed plan.');
  const raw = array(candidate.content?.parts).filter(p => p && !p.thought).map(p => p.text ?? '').join('');
  let obj;
  try { obj = typeof raw === 'string' && raw.length <= 2400 ? JSON.parse(raw) : null; } catch {}
  if (!obj || typeof obj !== 'object' || Array.isArray(obj) || typeof obj.action !== 'string')
    return fail(502, 'invalid_provider_response', 'The provider returned an invalid plan.');

  const spec = specs[request.module];
  const queryAction = 'query_' + request.module;
  const cleanStr = (v, max = 120) =>
    typeof v === 'string' && v.trim() && v.trim().length <= max && !/[\x00-\x1f\x7f]/.test(v) ? v.trim() : null;

  if (obj.action === 'none') {
    return Response.json({ version: 1, request_id: request.request_id, ok: true, module: request.module, proposal: { action: 'none' } });
  }

  if (obj.action === queryAction) {
    if (
      !spec.metrics.includes(obj.metric) ||
      (obj.period != null && (!periods.includes(obj.period) || (obj.period === 'tomorrow' && !(request.module === 'notes' && obj.metric === 'events'))))
    )
      return fail(502, 'invalid_provider_response', 'The provider returned an invalid read-only plan.');
    const proposal = { action: queryAction, metric: obj.metric };
    if (obj.period != null) proposal.period = obj.period;
    for (const key of spec.fields) {
      const value = obj[key];
      if (value == null) continue;
      const cleaned = cleanStr(value, key === 'text' ? 60 : 40);
      if (!cleaned) return fail(502, 'invalid_provider_response', 'The provider returned an invalid filter.');
      proposal[key] = cleaned;
    }
    if (queryAction === 'query_notes' && proposal.metric === 'notes' && !proposal.text)
      return fail(422, 'clarification_required', 'Provide a short Notes search keyword.');
    return Response.json({ version: 1, request_id: request.request_id, ok: true, module: request.module, proposal });
  }

  if (request.module === 'money' && (obj.action === 'add_expense' || obj.action === 'add_income')) {
    const amount = typeof obj.amount === 'number' && Number.isFinite(obj.amount) && obj.amount > 0 ? obj.amount : null;
    const description = cleanStr(obj.description, 120);
    if (!amount || !description) return fail(502, 'invalid_provider_response', 'The provider returned an incomplete transaction.');
    const proposal = { action: obj.action, amount, description };
    const category = cleanStr(obj.category, 40); if (category) proposal.category = category;
    const account = cleanStr(obj.account, 40); if (account) proposal.account = account;
    const date = cleanStr(obj.date, 10); if (date && /^\d{4}-\d{2}-\d{2}$/.test(date)) proposal.date = date;
    return Response.json({ version: 1, request_id: request.request_id, ok: true, module: request.module, proposal });
  }

  if (request.module === 'notes') {
    if (obj.action === 'add_note') {
      const bodyText = cleanStr(obj.body, 400);
      if (!bodyText) return fail(502, 'invalid_provider_response', 'The provider returned an empty note.');
      const proposal = { action: 'add_note', body: bodyText };
      const channel = cleanStr(obj.channel, 40); if (channel) proposal.channel = channel;
      return Response.json({ version: 1, request_id: request.request_id, ok: true, module: request.module, proposal });
    }
    if (obj.action === 'add_event') {
      const title = cleanStr(obj.title, 120);
      const date = cleanStr(obj.date, 10);
      if (!title || !date || !/^\d{4}-\d{2}-\d{2}$/.test(date))
        return fail(502, 'invalid_provider_response', 'The provider returned an incomplete event.');
      const proposal = { action: 'add_event', title, date };
      const time = cleanStr(obj.time, 5); if (time && /^\d{2}:\d{2}$/.test(time)) proposal.time = time;
      const location = cleanStr(obj.location, 80); if (location) proposal.location = location;
      return Response.json({ version: 1, request_id: request.request_id, ok: true, module: request.module, proposal });
    }
    if (obj.action === 'add_checklist' || obj.action === 'add_bring_list') {
      const items = array(obj.items).map(x => cleanStr(x, 80)).filter(Boolean);
      if (!items.length) return fail(502, 'invalid_provider_response', 'The provider returned an empty list.');
      const proposal = { action: obj.action, items };
      const title = cleanStr(obj.title, 80);
      if (obj.action === 'add_bring_list') {
        if (!title) return fail(502, 'invalid_provider_response', 'Bring list requires a title.');
        proposal.title = title;
      } else if (title) {
        proposal.title = title;
      }
      return Response.json({ version: 1, request_id: request.request_id, ok: true, module: request.module, proposal });
    }
  }

  return fail(502, 'invalid_provider_response', 'The provider returned an unsupported action.');
}

export default {
  async fetch(request, env) {
    const path = new URL(request.url).pathname;
    if (path === '/' && request.method === 'GET') return Response.json({ status: 'ok' });
    const authOnly = path === authPath;
    if (path !== queryPath && !authOnly) return errorResponse(404, 'not_found', 'Route not found.');
    if (request.method !== 'POST') return errorResponse(405, 'method_not_allowed', 'Use POST.');
    if (!env.ORBIT_TOKEN || env.ORBIT_TOKEN.length < 32 || env.ORBIT_TOKEN.length > 256) {
      return errorResponse(503, 'router_not_configured', 'The router token is not configured.');
    }
    if (!(await authorized(request, env.ORBIT_TOKEN))) {
      return errorResponse(401, 'unauthorized', 'The Orbit token is missing or invalid.');
    }
    if (authOnly) {
      return Response.json({ version: 1, ok: true, authenticated: true }, {
        headers: { 'Cache-Control': 'no-store' },
      });
    }
    let body;
    try {
      body = await readBody(request);
    } catch (error) {
      return error instanceof RangeError
        ? errorResponse(413, 'body_too_large', 'The request exceeds 720 KiB.')
        : errorResponse(400, 'invalid_json', 'Send valid UTF-8 JSON.');
    }
    const plan = prepareQuery(body, env);
    if (plan instanceof Response) return plan;

    const rawKey = env.GEMINI_API_KEY;
    const key = typeof rawKey === 'string' ? rawKey.trim() : '';
    if (!key) return errorResponse(503, 'provider_not_configured', 'The provider key is missing.', plan);

    const endpoint = 'https://generativelanguage.googleapis.com/v1beta/models/' + plan.model + ':generateContent';
    const headers = { 'x-goog-api-key': key };
    const signal = AbortSignal.timeout(20_000);

    let response;
    try {
      response = await fetch(endpoint, {
        method: 'POST',
        headers: { ...headers, 'Content-Type': 'application/json' },
        body: JSON.stringify(plan.body),
        redirect: 'manual',
        signal,
      });
    } catch (err) {
      const stage = signal.aborted ? 'fetch_timeout' : 'fetch_error';
      console.error(JSON.stringify({
        event: 'orbit_provider_failure',
        module: plan.module,
        model: plan.model,
        stage,
        error_name: err?.name ?? 'Error',
      }));
      return signal.aborted
        ? errorResponse(504, 'provider_timeout', 'The provider timed out.', { ...plan, failure_stage: stage })
        : errorResponse(502, 'provider_error', 'The provider request failed.', { ...plan, failure_stage: stage });
    }

    if (!response.ok) {
      if (response.body) await response.body.cancel();
      console.error(JSON.stringify({
        event: 'orbit_provider_failure',
        module: plan.module,
        model: plan.model,
        stage: 'upstream_http_error',
        upstream_status: response.status,
      }));
      return errorResponse(502, 'provider_error', 'The provider request failed.', {
        ...plan,
        upstream_status: response.status,
        failure_stage: 'upstream_http_error',
      });
    }

    let payload;
    try {
      payload = await response.json();
    } catch (err) {
      console.error(JSON.stringify({
        event: 'orbit_provider_failure',
        module: plan.module,
        model: plan.model,
        stage: 'json_parse_error',
        error_name: err?.name ?? 'SyntaxError',
      }));
      return errorResponse(502, 'invalid_provider_response', 'The provider returned malformed JSON.', {
        ...plan,
        failure_stage: 'json_parse_error',
      });
    }

    return parseProposal(plan, payload);
  },
};
