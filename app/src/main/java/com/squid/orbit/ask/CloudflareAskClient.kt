package com.squid.orbit.ask

import com.squid.orbit.core.json.JsonValue
import com.squid.orbit.core.json.parseJson
import com.squid.orbit.core.json.writeJson
import com.squid.orbit.feature.ai.data.AiRunOutcome
import com.squid.orbit.feature.ai.domain.AiAction
import com.squid.orbit.feature.ai.domain.AiIntent
import com.squid.orbit.feature.ai.domain.AiProposal
import com.squid.orbit.feature.ai.domain.AiStopReason
import com.squid.orbit.feature.ai.domain.AiValidationResult
import com.squid.orbit.feature.ai.domain.AiValidator
import java.io.IOException
import java.io.InterruptedIOException
import java.time.LocalDate
import java.util.UUID
import java.util.concurrent.TimeUnit
import kotlin.coroutines.resume
import kotlinx.coroutines.suspendCancellableCoroutine
import okhttp3.Call
import okhttp3.Callback
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import okhttp3.Response

internal enum class CloudModule(val wire: String, val provider: String) {
    Money("money", "Gemini"), Notes("notes", "OpenAI")
}

internal object CloudflareAskClient {
    private const val Endpoint =
        "https://orbit.example.invalid/webhook/orbit-ai/v1/query"
    private const val AuthEndpoint =
        "https://orbit.example.invalid/webhook/orbit-ai/v1/auth"
    private const val MaxResponseBytes = 16_384L

    private val client = OkHttpClient.Builder()
        .connectTimeout(10, TimeUnit.SECONDS)
        .readTimeout(25, TimeUnit.SECONDS)
        .callTimeout(30, TimeUnit.SECONDS)
        .retryOnConnectionFailure(false)
        .followRedirects(false)
        .followSslRedirects(false)
        .build()

    internal fun validToken(token: String): Boolean =
        token.length in 32..256 && token.all { it in '!'..'~' }

    internal fun pastedToken(input: String): String? = input.trim().takeIf(::validToken)

    private val authClient by lazy {
        client.newBuilder().callTimeout(10, TimeUnit.SECONDS).build()
    }

    internal fun authenticationRequest(token: String): Request {
        require(validToken(token))
        return Request.Builder().url(AuthEndpoint)
            .header("X-Orbit-Token", token)
            .header("Accept", "application/json")
            .header("Cache-Control", "no-store")
            .post(ByteArray(0).toRequestBody())
            .build()
    }

    suspend fun authenticate(token: String): String? = suspendCancellableCoroutine { continuation ->
        val call = authClient.newCall(authenticationRequest(token))
        continuation.invokeOnCancellation { call.cancel() }
        call.enqueue(object : Callback {
            override fun onFailure(call: Call, e: IOException) {
                if (continuation.isActive) continuation.resume(connectionError(e))
            }

            override fun onResponse(call: Call, response: Response) {
                val result = try {
                    response.use {
                        val source = it.body?.source()
                        val body = if (it.code == 200 && source?.request(1025) == false) {
                            source.readUtf8()
                        } else ""
                        authenticationError(it.code, body)
                    }
                } catch (e: IOException) {
                    connectionError(e)
                }
                if (continuation.isActive) continuation.resume(result)
            }
        })
    }

    private fun connectionError(e: IOException): String =
        if (e is InterruptedIOException) "Connection test timed out." else "Could not reach the Orbit Worker."

    internal fun authenticationError(status: Int, body: String): String? {
        if (status == 200) {
            val fields = (runCatching { parseJson(body) }.getOrNull() as? JsonValue.Obj)?.fields
            return if (fields?.get("version") == JsonValue.Num(1.0) &&
                fields["ok"] == JsonValue.Bool(true) && fields["authenticated"] == JsonValue.Bool(true)
            ) null else "The Worker returned an invalid authentication response."
        }
        return when (status) {
            401, 403 -> "Orbit token rejected. Check the saved token."
            404, 405 -> "The Worker authentication endpoint is unavailable."
            408, 504 -> "Connection test timed out."
            429 -> "Too many connection attempts. Try again later."
            503 -> "The Orbit Worker authentication service is unavailable."
            else -> "Connection test failed (HTTP $status)."
        }
    }

    internal fun request(
        prompt: String,
        module: CloudModule,
        token: String,
        requestId: String,
        today: LocalDate? = null,
    ): Request {
        require(prompt.isNotBlank() && prompt.trim().length <= 1200 && validToken(token))
        val payload = buildMap<String, JsonValue> {
            put("version", JsonValue.Num(1.0))
            put("request_id", JsonValue.Str(requestId))
            put("module", JsonValue.Str(module.wire))
            put("operation", JsonValue.Str("query"))
            put("cloud_consent", JsonValue.Bool(true))
            put("prompt", JsonValue.Str(prompt.trim()))
            if (today != null) put("today", JsonValue.Str(today.toString()))
        }
        val body = writeJson(JsonValue.Obj(payload))
        return Request.Builder().url(Endpoint)
            .header("X-Orbit-Token", token)
            .header("Accept", "application/json")
            .post(body.toRequestBody("application/json".toMediaType()))
            .build()
    }

    suspend fun propose(prompt: String, today: LocalDate, module: CloudModule, token: String): AiRunOutcome {
        if (prompt.isBlank() || prompt.trim().length > 1200) {
            return AiRunOutcome.Failed("Enter a cloud question of at most 1,200 characters.")
        }
        if (!validToken(token)) return AiRunOutcome.Failed("Set a valid Orbit token in Cloud query.")
        val id = UUID.randomUUID().toString()
        val started = System.nanoTime()
        return suspendCancellableCoroutine { continuation ->
            val call = client.newCall(request(prompt, module, token, id, today))
            continuation.invokeOnCancellation { call.cancel() }
            call.enqueue(object : Callback {
                override fun onFailure(call: Call, e: IOException) {
                    val message = if (e is InterruptedIOException) "Orbit AI timed out."
                        else "Could not connect to Orbit AI."
                    if (continuation.isActive) continuation.resume(AiRunOutcome.Failed(message))
                }

                override fun onResponse(call: Call, response: Response) {
                    val result = try {
                        response.use {
                            val source = it.body?.source()
                            val oversized = source?.request(MaxResponseBytes + 1) == true
                            val body = if (oversized) "" else source?.readUtf8().orEmpty()
                            decode(it.code, body, module, id, today, (System.nanoTime() - started) / 1_000_000, prompt)
                        }
                    } catch (e: IOException) {
                        AiRunOutcome.Failed(if (e is InterruptedIOException) "Orbit AI timed out." else "Orbit AI response could not be read.")
                    }
                    if (continuation.isActive) continuation.resume(result)
                }
            })
        }
    }

    internal fun decode(
        status: Int,
        body: String,
        module: CloudModule,
        id: String,
        today: LocalDate,
        elapsed: Long = 0,
        prompt: String = "",
    ): AiRunOutcome {
        val fields = (runCatching { parseJson(body) }.getOrNull() as? JsonValue.Obj)?.fields
        if (status !in 200..299) {
            val errorObj = (fields?.get("error") as? JsonValue.Obj)?.fields
            val error = errorObj?.get("code")
            val upstream = (errorObj?.get("upstream_status") as? JsonValue.Num)?.value?.toInt()
            val upstreamNote = if (upstream != null) " (upstream HTTP $upstream)" else ""
            val provider = module.provider
            return AiRunOutcome.Failed(when {
                error == JsonValue.Str("consent_required") -> "Cloud AI requires your consent."
                error == JsonValue.Str("provider_not_configured") -> "$provider is not configured on the Orbit Worker."
                error == JsonValue.Str("provider_timeout") -> "$provider timed out."
                error == JsonValue.Str("provider_quota") -> "$provider quota or rate limit reached$upstreamNote. Try again later."
                error == JsonValue.Str("provider_auth_error") -> "$provider API key was rejected on the Orbit Worker$upstreamNote."
                error == JsonValue.Str("provider_unavailable") -> "$provider is temporarily unavailable$upstreamNote. Try again shortly."
                error == JsonValue.Str("provider_bad_request") -> "$provider rejected the request or model ID$upstreamNote."
                error == JsonValue.Str("invalid_provider_response") -> "$provider returned an invalid query plan."
                error == JsonValue.Str("clarification_required") -> "Include a short Notes search keyword."
                error == JsonValue.Str("plan_refused") -> "$provider declined to process this question."
                error == JsonValue.Str("provider_error") -> when (upstream) {
                    429 -> "$provider quota or rate limit reached (upstream HTTP 429). Try again later."
                    401, 403 -> "$provider API key was rejected on the Orbit Worker (upstream HTTP $upstream)."
                    503 -> "$provider is temporarily unavailable (upstream HTTP 503). Try again shortly."
                    400, 404 -> "$provider rejected the request or model ID (upstream HTTP $upstream)."
                    null -> "$provider could not complete the request. The Worker did not provide an upstream status."
                    else -> "$provider could not complete the request (upstream HTTP $upstream)."
                }
                status == 404 -> "The Orbit AI endpoint was not found (HTTP 404)."
                status == 401 || status == 403 -> "The Orbit AI request was not authorized. Check the Orbit token."
                status == 429 -> "The Orbit Worker is rate limited. Try again later."
                status == 408 || status == 504 -> "The Orbit Worker timed out before receiving a response."
                status == 503 && error == JsonValue.Str("router_not_configured") -> "The Orbit AI Worker is missing its server token."
                status >= 500 -> "The Orbit Worker is unavailable (HTTP $status)."
                else -> "Orbit AI rejected this request (HTTP $status)."
            })
        }
        val invalid = AiRunOutcome.Failed("Orbit AI returned an invalid query response.")
        if (fields?.get("version") != JsonValue.Num(1.0) ||
            fields["request_id"] != JsonValue.Str(id) || fields["ok"] != JsonValue.Bool(true) ||
            fields["module"] != JsonValue.Str(module.wire)
        ) return invalid
        val proposal = fields["proposal"] as? JsonValue.Obj ?: return invalid
        val accepted = AiValidator.validate(proposal, today) as? AiValidationResult.Accepted ?: return invalid
        val action = accepted.action
        val allowedForMoney = action is AiAction.QueryMoney ||
            action is AiAction.AddExpense ||
            action is AiAction.AddIncome ||
            action is AiAction.None
        val allowedForNotes = action is AiAction.QueryNotes ||
            action is AiAction.AddNote ||
            action is AiAction.AddEvent ||
            action is AiAction.AddChecklist ||
            action is AiAction.AddBringList ||
            action is AiAction.SuggestItems ||
            action is AiAction.None
        if (module == CloudModule.Money && !allowedForMoney ||
            module == CloudModule.Notes && !allowedForNotes
        ) return invalid
        val reconciled = if (prompt.isNotBlank()) AiIntent.reconcile(action, prompt, today) else null
        return AiRunOutcome.Proposed(AiProposal(
            action = reconciled?.action ?: action,
            rawOutput = writeJson(proposal),
            stopReason = AiStopReason.EndOfTurn,
            elapsedMs = elapsed,
            firstTokenMs = elapsed,
            tokenCount = 0,
            corrections = reconciled?.corrections.orEmpty(),
        ))
    }
}
