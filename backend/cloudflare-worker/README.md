# Self-host Ask Orbit with Cloudflare Workers and Gemini

Use your own Cloudflare account and Gemini project to enable cloud requests for **Money** and **Notes**. Gym cloud routing is disabled. The Android app connects directly to your Worker, which validates requests and calls Gemini. You can skip this guide if you only want offline tracking and local Quick Ask shortcuts.

**No shared backend or API key is provided.** Your Google project supplies the Gemini quota and pays any applicable charges. Anyone with your Worker URL and Orbit token can use that quota. This template uses one shared token with no per-user quotas. Keep it for personal use.

| Value | Where it belongs |
| --- | --- |
| `GEMINI_API_KEY` | Cloudflare Worker secret only. Never enter it in Orbit or bundle it in an APK. |
| `ORBIT_TOKEN` | A separate random secret saved in your Worker and entered in your installed app. |
| Worker URL | Your Android source and URL test. The URL alone does not authorize requests. |

## 1. Create your Gemini key

1. Sign in to [Google AI Studio](https://aistudio.google.com/apikey) and select **Create API key**.
2. Choose a Google Cloud project you control. If needed, create or import a project using [Google’s setup guide](https://ai.google.dev/gemini-api/docs/api-key).
3. Check the project’s [billing plan](https://ai.google.dev/gemini-api/docs/billing) and quota before sending requests. Keep the key in a password manager for step 4.

## 2. Generate a separate Orbit token

Use a password manager to generate a random 64-character alphanumeric string. Save it as `ORBIT_TOKEN`. The Android client accepts 32–256 printable ASCII characters without spaces. Never reuse your Gemini key as this token.

## 3. Deploy your own Worker

Install a current Node.js LTS release with npm. From the repository root, run the following commands in PowerShell, macOS Terminal, or a Linux shell.

```sh
cd backend/cloudflare-worker
node --test auth.test.mjs query.test.mjs
npx wrangler login
npx wrangler whoami
```

The three tests mock provider requests. Simulated failure logs are expected. Confirm that Wrangler shows your intended Cloudflare account.

Copy [wrangler.toml.example](wrangler.toml.example) to `wrangler.toml` in the same folder. In the copy, replace `orbit-router-example` with a unique name for a **new** Worker. Leave the entry point unchanged. Keep credentials out of this file.

```sh
npx wrangler deploy
```

Complete the workers.dev setup if prompted. Save the HTTPS URL printed by Wrangler. The Worker rejects protected requests until you add the secrets.

## 4. Add the secrets to Cloudflare

Run each command separately in the Worker directory. Paste the corresponding value into the interactive prompt. Do not append the secret to the command.

```sh
npx wrangler secret put ORBIT_TOKEN
npx wrangler secret put GEMINI_API_KEY
npx wrangler secret list
```

Check that both names appear. The optional `GEMINI_MODEL` binding overrides the default `gemini-flash-lite-latest` model. See [Cloudflare’s secrets guide](https://developers.cloudflare.com/workers/configuration/secrets/).

Open your Worker URL in a browser. The root path should return `{"status":"ok"}`. This confirms that the Worker is reachable. It does not test either secret.

## 5. Point Android at your Worker

The repository uses `orbit.example.invalid` so a fresh build cannot call the author's service. The endpoint is compiled into the app. Changing the token alone cannot redirect an existing APK.

1. Open the repository root in Android Studio.
2. In [CloudflareAskClient.kt](../../app/src/main/java/com/squid/orbit/ask/CloudflareAskClient.kt), replace **both** occurrences of `https://orbit.example.invalid` with your Worker origin, without a trailing slash. Keep the two paths below unchanged.
3. Make the same replacement in [CloudflareAskClientTest.kt](../../app/src/test/java/com/squid/orbit/ask/CloudflareAskClientTest.kt).
4. Rebuild and install the app using Android Studio **Run**. See the [Android build instructions](../../README.md#getting-started).

| Method | Path | Purpose |
| --- | --- | --- |
| POST | `/webhook/orbit-ai/v1/auth` | Verify the Orbit token without calling Gemini |
| POST | `/webhook/orbit-ai/v1/query` | Process a consented Money or Notes request |

## 6. Connect and verify

1. Open **Settings → Ask Orbit AI** in the rebuilt app.
2. Enter your **Orbit token**, select **Save token**, then **Test Connection**. Expect “Orbit token authenticated.”
3. To test Gemini, type “Add a note called Orbit setup test” in Ask Orbit and approve cloud processing if prompted. This sends the prompt to your Worker and Gemini and may incur charges. Dismiss the preview to avoid saving the note.

## Troubleshooting

| Symptom | What to check |
| --- | --- |
| Cannot reach the Worker or HTTP 404 | Verify the HTTPS origin and both paths, then rebuild and reinstall. |
| HTTP 401 | Save the same Orbit token you configured in Cloudflare. |
| HTTP 503 | Check the Worker secrets, token length, and model configuration. |
| Authentication succeeds but queries fail | Check cloud consent, Gemini key permissions, model availability, and project quota. Test with Money or Notes. |

If a token or key leaks, replace it immediately. For an Orbit token, repeat the corresponding secret command and update the app. For a Gemini key, revoke the exposed key in Google AI Studio and configure a replacement in Cloudflare. Never publish real secrets in screenshots, commits, or support tickets.
