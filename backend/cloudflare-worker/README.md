# Ask Orbit | Cloudflare Worker

This standalone Worker turns Money and Notes requests into structured proposals using Gemini. The Android app handles local records and confirmation. No n8n instance is required.

| POST route | Behavior |
| --- | --- |
| `/webhook/orbit-ai/v1/auth` | Checks the shared token without contacting Gemini. |
| `/webhook/orbit-ai/v1/query` | Validates the request and cloud consent, calls Gemini, then parses the proposal. Gym requests are disabled. Images require Notes and separate image consent. |

Both routes expect the `X-Orbit-Token` header. The token grants access to a shared provider quota. Keep it private and separate from the Gemini key.

## Local setup

1. Copy `wrangler.toml.example` to `wrangler.toml` and choose your own Worker name.
2. Copy `.dev.vars.example` to `.dev.vars`. Set `ORBIT_TOKEN` to a random 32–256 character secret and `GEMINI_API_KEY` to your own provider key. Optionally set `GEMINI_MODEL` to select a different compatible model.
3. From this directory, run `npx wrangler dev`. Real query requests can incur provider charges.

For a hosted instance, configure both secrets in Cloudflare and point the Android client at your Worker. Keep the Gemini key exclusively on the server. This example uses one shared token and does not provide per-user accounts or quotas.

## Offline tests

Run `node --test auth.test.mjs query.test.mjs` with Node.js 22. Provider calls are mocked. Failure logs are expected during error-handling tests.
