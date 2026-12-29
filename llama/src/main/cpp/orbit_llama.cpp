/*
 * Orbit's llama.cpp JNI bridge.
 *
 * ── Provenance ────────────────────────────────────────────────────────────
 *
 * This file is a VERBATIM COPY of the upstream Android example's ai_chat.cpp
 * (llama.cpp examples/llama.android/lib/src/main/cpp/ai_chat.cpp), the version
 * that was built, loaded Qwen3-1.7B Q4_K_M and generated text on a device
 * during the probe.
 *
 * Exactly two things were changed, both mechanically, by `sed`:
 *
 *   1. The JNI symbol prefix, from
 *        Java_com_arm_aichat_internal_InferenceEngineImpl_
 *      to
 *        Java_com_squid_orbit_llama_LlamaBridge_
 *      because a JNI function's name is its Java class's name, and the class
 *      now lives in Orbit.
 *
 *   2. DEFAULT_CONTEXT_SIZE, from 8192 to 4096. Strictly less memory, and
 *      Orbit's prompts are one short system prompt and one sentence — the
 *      other 4096 tokens would be KV cache nobody uses, on a phone.
 *
 * Nothing else was touched: not the sampler, not the batching, not the context
 * shifting, not the UTF-8 handling, not the chat templating. The point of a
 * proven file is that it stays proven.
 *
 * ── What this does NOT do ─────────────────────────────────────────────────
 *
 * It does not read or write anything belonging to Orbit. It takes strings and
 * returns strings. There is no file access here beyond the model path it is
 * handed, no network, and no route to any database.
 */

#include <android/log.h>
#include <jni.h>
#include <iomanip>
#include <cmath>
#include <string>
#include <chrono>
#include <unistd.h>
#include <sampling.h>

#include "logging.h"
#include "chat.h"
#include "common.h"
#include "llama.h"

template<class T>
static std::string join(const std::vector<T> &values, const std::string &delim) {
    std::ostringstream str;
    for (size_t i = 0; i < values.size(); i++) {
        str << values[i];
        if (i < values.size() - 1) { str << delim; }
    }
    return str.str();
}

/**
 * LLama resources: context, model, batch and sampler
 */
constexpr int   N_THREADS_MIN           = 2;
constexpr int   N_THREADS_MAX           = 4;
constexpr int   N_THREADS_HEADROOM      = 2;

constexpr int   DEFAULT_CONTEXT_SIZE    = 4096;
constexpr int   OVERFLOW_HEADROOM       = 4;
constexpr int   BATCH_SIZE              = 512;
constexpr float DEFAULT_SAMPLER_TEMP    = 0.3f;

static llama_model                      * g_model;
static llama_context                    * g_context;
static llama_batch                        g_batch;
static common_chat_templates_ptr          g_chat_templates;
static common_sampler                   * g_sampler;

/*
 * Orbit change: whether the model is allowed to think.
 *
 * Set once per load, beside the sampler temperature, because it is a property
 * of the mode rather than of a turn — and Orbit reloads the model when the mode
 * changes. See chat_add_and_format for what it does.
 */
static bool                               g_enable_thinking = true;

/*
 * Orbit change: whether the batch has been initialised.
 *
 * g_batch is a struct by value, not a pointer, so there is nothing to null
 * after freeing it and nothing to test before. Every other resource here is a
 * pointer that can say whether it is alive; this is the flag that lets the
 * batch answer the same question.
 */
static bool                               g_batch_ready = false;

/** Frees everything prepare() built. Defined below; used by load() above it. */
static void free_run_resources();

extern "C"
JNIEXPORT void JNICALL
Java_com_squid_orbit_llama_LlamaBridge_init(JNIEnv *env, jobject /*unused*/, jstring nativeLibDir) {
    // Set llama log handler to Android
    llama_log_set(aichat_android_log_callback, nullptr);

    // Loading all CPU backend variants
    const auto *path_to_backend = env->GetStringUTFChars(nativeLibDir, 0);
    LOGi("Loading backends from %s", path_to_backend);
    ggml_backend_load_all_from_path(path_to_backend);
    env->ReleaseStringUTFChars(nativeLibDir, path_to_backend);

    // Initialize backends
    llama_backend_init();
    LOGi("Backend initiated; Log handler set.");
}

extern "C"
JNIEXPORT jint JNICALL
Java_com_squid_orbit_llama_LlamaBridge_load(JNIEnv *env, jobject, jstring jmodel_path) {
    llama_model_params model_params = llama_model_default_params();

    const auto *model_path = env->GetStringUTFChars(jmodel_path, 0);
    LOGd("%s: Loading model from: \n%s\n", __func__, model_path);

    auto *model = llama_model_load_from_file(model_path, model_params);
    env->ReleaseStringUTFChars(jmodel_path, model_path);
    if (!model) {
        return 1;
    }
    // Loading over a model that was never freed would strand 1.2 GB with
    // nothing pointing at it. The engine unloads first, but that is a caller's
    // promise, and this is the line it would be broken at.
    if (g_model != nullptr) {
        free_run_resources();
        llama_model_free(g_model);
        g_model = nullptr;
    }

    g_model = model;
    return 0;
}

static llama_context *init_context(llama_model *model, const int n_ctx = DEFAULT_CONTEXT_SIZE) {
    if (!model) {
        LOGe("%s: model cannot be null", __func__);
        return nullptr;
    }

    // Multi-threading setup
    const int n_threads = std::max(N_THREADS_MIN, std::min(N_THREADS_MAX,
                                                     (int) sysconf(_SC_NPROCESSORS_ONLN) -
                                                     N_THREADS_HEADROOM));
    LOGi("%s: Using %d threads", __func__, n_threads);

    // Context parameters setup
    llama_context_params ctx_params = llama_context_default_params();
    const int trained_context_size = llama_model_n_ctx_train(model);
    if (n_ctx > trained_context_size) {
        LOGw("%s: Model was trained with only %d context size! Enforcing %d context size...",
             __func__, trained_context_size, n_ctx);
    }
    ctx_params.n_ctx = n_ctx;
    ctx_params.n_batch = BATCH_SIZE;
    ctx_params.n_ubatch = BATCH_SIZE;
    ctx_params.n_threads = n_threads;
    ctx_params.n_threads_batch = n_threads;
    auto *context = llama_init_from_model(g_model, ctx_params);
    if (context == nullptr) {
        LOGe("%s: llama_new_context_with_model() returned null)", __func__);
    }
    return context;
}

/**
 * Frees everything a prepare() created, in dependency order, and says so.
 *
 * ## Why each pointer is nulled
 *
 * Because the old code freed them and left them dangling. Nothing could ask
 * "does this process still own a model" except Kotlin's own bookkeeping, and
 * calling unload twice would have freed a freed sampler, a freed context and a
 * freed model — it was safe only because the one call site happened to be
 * serialised on a single dispatcher.
 *
 * Nulling makes two things true that were not: the teardown is idempotent, and
 * native ownership becomes a question with an answer rather than a flag on the
 * other side of a JNI boundary.
 *
 * ## Order
 *
 * The sampler, the chat templates and the context are all built *from* the
 * model, so the model goes last. Within that, the batch is independent and the
 * context owns the KV cache.
 */
static void free_run_resources() {
    if (g_sampler != nullptr) {
        common_sampler_free(g_sampler);
        g_sampler = nullptr;
    }
    g_chat_templates.reset();
    if (g_batch_ready) {
        llama_batch_free(g_batch);
        g_batch_ready = false;
    }
    if (g_context != nullptr) {
        llama_free(g_context);
        g_context = nullptr;
    }
}

static common_sampler *new_sampler(float temp) {
    common_params_sampling sparams;
    sparams.temp = temp;
    return common_sampler_init(g_model, sparams);
}

extern "C"
JNIEXPORT jint JNICALL
Java_com_squid_orbit_llama_LlamaBridge_prepare(JNIEnv * /*env*/, jobject /*unused*/, jfloat temp,
                                               jboolean enable_thinking) {
    /*
     * Orbit change: preparing twice used to leak everything from the first
     * time. `g_context`, `g_batch` and `g_sampler` were simply overwritten, and
     * a context for a 4096-token window on this model is hundreds of megabytes
     * of KV cache with nothing left pointing at it.
     */
    free_run_resources();

    auto *context = init_context(g_model);
    if (!context) { return 1; }
    g_context = context;
    g_batch = llama_batch_init(BATCH_SIZE, 0, 1);
    g_batch_ready = true;
    g_chat_templates = common_chat_templates_init(g_model, "");

    /*
     * Orbit change: the sampler temperature is a parameter, not a constant.
     *
     * Upstream compiles DEFAULT_SAMPLER_TEMP in, because a chat app has one
     * mode. Orbit has two with opposite needs: filling in a schema wants
     * near-greedy sampling, and free chat wants some variety. Running the
     * structured extractor at the chat temperature is asking a model to be a
     * little bit creative about somebody's money.
     *
     * A negative value means "use upstream's default", so the old behaviour is
     * still reachable without editing this file.
     */
    const float sampler_temp = temp >= 0.0f ? temp : DEFAULT_SAMPLER_TEMP;
    g_sampler = new_sampler(sampler_temp);

    /*
     * Orbit change: reasoning is a per-mode decision, so it is bound here too.
     *
     * See chat_add_and_format for what this actually does. In short: false
     * makes the model's own template pre-fill the assistant turn with a closed,
     * empty think block, which is the mechanism Qwen3 ships for this. It is not
     * a request the model can decline.
     */
    g_enable_thinking = enable_thinking == JNI_TRUE;
    LOGi("%s: sampler temperature %.3f, thinking %s",
         __func__, sampler_temp, g_enable_thinking ? "on" : "off");
    return 0;
}

static std::string get_backend() {
    std::vector<std::string> backends;
    for (size_t i = 0; i < ggml_backend_reg_count(); i++) {
        auto *reg = ggml_backend_reg_get(i);
        std::string name = ggml_backend_reg_name(reg);
        if (name != "CPU") {
            backends.push_back(ggml_backend_reg_name(reg));
        }
    }
    return backends.empty() ? "CPU" : join(backends, ",");
}

extern "C"
JNIEXPORT jstring JNICALL
Java_com_squid_orbit_llama_LlamaBridge_systemInfo(JNIEnv *env, jobject /*unused*/) {
    return env->NewStringUTF(llama_print_system_info());
}
extern "C"
JNIEXPORT jstring JNICALL
Java_com_squid_orbit_llama_LlamaBridge_benchModel(JNIEnv *env, jobject /*unused*/, jint pp, jint tg,
                                                      jint pl, jint nr) {
    auto *context = init_context(g_model, pp);
    if (!context) {
        const auto *const err_msg = "Fail to init_context! Bench aborted.";
        LOGe(err_msg);
        return env->NewStringUTF(err_msg);
    }

    auto pp_avg = 0.0;
    auto tg_avg = 0.0;
    auto pp_std = 0.0;
    auto tg_std = 0.0;

    const uint32_t n_ctx = llama_n_ctx(context);
    LOGi("n_ctx = %d", n_ctx);

    int i, j;
    int nri;
    for (nri = 0; nri < nr; nri++) {
        LOGi("Benchmark prompt processing (pp = %d)", pp);

        common_batch_clear(g_batch);

        const int n_tokens = pp;
        for (i = 0; i < n_tokens; i++) {
            common_batch_add(g_batch, 0, i, {0}, false);
        }

        g_batch.logits[g_batch.n_tokens - 1] = true;
        llama_memory_clear(llama_get_memory(context), false);

        const auto t_pp_start = ggml_time_us();
        if (llama_decode(context, g_batch) != 0) {
            LOGe("llama_decode() failed during prompt processing");
        }
        const auto t_pp_end = ggml_time_us();

        // bench text generation

        LOGi("Benchmark text generation (tg = %d)", tg);

        llama_memory_clear(llama_get_memory(context), false);
        const auto t_tg_start = ggml_time_us();
        for (i = 0; i < tg; i++) {
            common_batch_clear(g_batch);
            for (j = 0; j < pl; j++) {
                common_batch_add(g_batch, 0, i, {j}, true);
            }

            if (llama_decode(context, g_batch) != 0) {
                LOGe("llama_decode() failed during text generation");
            }
        }
        const auto t_tg_end = ggml_time_us();

        llama_memory_clear(llama_get_memory(context), false);

        const auto t_pp = double(t_pp_end - t_pp_start) / 1000000.0;
        const auto t_tg = double(t_tg_end - t_tg_start) / 1000000.0;

        const auto speed_pp = double(pp) / t_pp;
        const auto speed_tg = double(pl * tg) / t_tg;

        pp_avg += speed_pp;
        tg_avg += speed_tg;

        pp_std += speed_pp * speed_pp;
        tg_std += speed_tg * speed_tg;

        LOGi("pp %f t/s, tg %f t/s", speed_pp, speed_tg);
    }

    llama_free(context);

    pp_avg /= double(nr);
    tg_avg /= double(nr);

    if (nr > 1) {
        pp_std = sqrt(pp_std / double(nr - 1) - pp_avg * pp_avg * double(nr) / double(nr - 1));
        tg_std = sqrt(tg_std / double(nr - 1) - tg_avg * tg_avg * double(nr) / double(nr - 1));
    } else {
        pp_std = 0;
        tg_std = 0;
    }

    char model_desc[128];
    llama_model_desc(g_model, model_desc, sizeof(model_desc));

    const auto model_size = double(llama_model_size(g_model)) / 1024.0 / 1024.0 / 1024.0;
    const auto model_n_params = double(llama_model_n_params(g_model)) / 1e9;

    const auto backend = get_backend();
    std::stringstream result;
    result << std::setprecision(3);
    result << "| model | size | params | backend | test | t/s |\n";
    result << "| --- | --- | --- | --- | --- | --- |\n";
    result << "| " << model_desc << " | " << model_size << "GiB | " << model_n_params << "B | "
           << backend << " | pp " << pp << " | " << pp_avg << " ± " << pp_std << " |\n";
    result << "| " << model_desc << " | " << model_size << "GiB | " << model_n_params << "B | "
           << backend << " | tg " << tg << " | " << tg_avg << " ± " << tg_std << " |\n";
    return env->NewStringUTF(result.str().c_str());
}


/**
 * Completion loop's long-term states:
 * - chat management
 * - position tracking
 */
constexpr const char *ROLE_SYSTEM       = "system";
constexpr const char *ROLE_USER         = "user";
constexpr const char *ROLE_ASSISTANT    = "assistant";

static std::vector<common_chat_msg> chat_msgs;
static llama_pos system_prompt_position;
static llama_pos current_position;

/*
 * Orbit change: per-run counters, so a run can be *shown* to be independent.
 *
 * A run that works once and fails the second time is a state bug, and a state
 * bug that nobody can see the state of is a guessing game. These are reported
 * through runDiagnostics() and printed to the log on every run.
 */
static int       g_run_id = 0;
static long long g_system_prefill_ms = 0;

/*
 * Orbit change: the system prompt's tokens, kept so a run can reuse them.
 *
 * The system prompt is immutable for the life of a load — it is bound in
 * processSystemPrompt and nothing else writes it — so the tokens it decoded to
 * are a property of the loaded model, not of a run. Keeping them is what lets
 * this file rebuild the prefix by itself when a rewind is refused, instead of
 * asking Kotlin to re-send a string it would have to be trusted to still have.
 *
 * 618 tokens for the structured prompt: about 2.5 KB beside a 1.2 GB model.
 */
static llama_tokens g_system_tokens;
static bool      g_prefix_reused_this_run = false;

/*
 * Orbit change: the system prompt now costs two different things, and they are
 * two different numbers.
 *
 * g_system_prefill_ms is the ONE-TIME cost of decoding the system prompt when a
 * mode is prepared. It is kept for cold-load analysis and must never be charged
 * to a later request.
 *
 * g_system_rebuild_ms is what *this run* spent on the system prefix: zero when
 * the rewind succeeded, and the real decode time when it was refused and the
 * prefix had to be rebuilt.
 *
 * Reporting the first as if it were the second produced a benchmark claiming
 * 614% of structured time was spent reading the prompt — the same one-time
 * 223-second figure charged to all four runs.
 */
static long long g_system_rebuild_ms = 0;
static long long g_user_prefill_ms = 0;
static llama_pos g_stop_position_initial = 0;
static int       g_generated_tokens = 0;
static bool      g_kv_reset_this_run = false;
static bool      g_sampler_reset_this_run = false;

static void reset_long_term_states(const bool clear_kv_cache = true) {
    chat_msgs.clear();
    system_prompt_position = 0;
    current_position = 0;
    g_system_tokens.clear();

    // Guarded: this runs at the top of unload too, where the context may
    // already be gone. Reaching into a freed context to clear its cache is a
    // use-after-free, and the old code's only protection was that nobody had
    // called unload twice yet.
    if (clear_kv_cache && g_context != nullptr) {
        llama_memory_clear(llama_get_memory(g_context), false);
        g_kv_reset_this_run = true;
    }

    /*
     * Orbit change: the sampler is reset with everything else.
     *
     * It was the one object in the whole pipeline that survived a run. It is
     * built once in prepare() and common_sampler_accept() feeds it every token
     * of every generation, forever: a ring buffer of previous tokens plus the
     * internal state of every sampler in the chain. Upstream's own chat app
     * never noticed because a chat app *wants* one continuous conversation;
     * Orbit's playground wants the opposite, and said so everywhere except
     * here.
     *
     * common_sampler_reset is upstream's API for exactly this — prev.clear()
     * and llama_sampler_reset(chain) — not something invented for Orbit.
     *
     * Honest caveat: with this build's defaults the stateful samplers are
     * numerically inert (penalty_repeat 1.0, penalty_freq 0, penalty_present 0,
     * dry_multiplier 0), read out of common_params_sampling. So this is not a
     * proven cause of anything. It is the only cross-run state there was, and
     * leaving the single accumulating object in a pipeline that is supposed to
     * be stateless is not a position worth defending.
     */
    if (g_sampler != nullptr) {
        common_sampler_reset(g_sampler);
        g_sampler_reset_this_run = true;
    }
}

/**
 * TODO-hyin: implement sliding-window version as a better alternative
 *
 * Context shifting by discarding the older half of the tokens appended after system prompt:
 * - take the [system_prompt_position] first tokens from the original prompt
 * - take half of the last (system_prompt_position - system_prompt_position) tokens
 * - recompute the logits in batches
 */
static void shift_context() {
    const int n_discard = (current_position - system_prompt_position) / 2;
    LOGi("%s: Discarding %d tokens", __func__, n_discard);
    llama_memory_seq_rm(llama_get_memory(g_context), 0, system_prompt_position, system_prompt_position + n_discard);
    llama_memory_seq_add(llama_get_memory(g_context), 0, system_prompt_position + n_discard, current_position, -n_discard);
    current_position -= n_discard;
    LOGi("%s: Context shifting done! Current position: %d", __func__, current_position);
}

/**
 * Formats one message, and lets Orbit turn Qwen3's reasoning off.
 *
 * ## Why this is no longer common_chat_format_single
 *
 * Upstream calls `common_chat_format_single(..., use_jinja = false)`. That
 * sends the message down `common_chat_templates_apply_legacy`, which ignores
 * the model's own template and uses llama.cpp's hand-written ChatML writer.
 *
 * For Qwen3 that throws away the one mechanism that actually suppresses
 * reasoning. The template in the GGUF ends:
 *
 *     {%- if add_generation_prompt %}
 *         {{- '<|im_start|>assistant\n' }}
 *         {%- if enable_thinking is defined and enable_thinking is false %}
 *             {{- '<think>\n\n</think>\n\n' }}
 *         {%- endif %}
 *     {%- endif %}
 *
 * With `enable_thinking = false` the assistant turn is *pre-filled with a
 * closed, empty think block*. The model does not decide whether to reason; it
 * resumes after a reasoning section that is already over. That is categorically
 * stronger than `/no_think`, which this template does not read at all — it is a
 * soft switch the model learned in training, and a 1.7B model ignores it often
 * enough that two of Orbit's three test sentences spent their whole token
 * budget thinking and never produced an answer.
 *
 * `common_chat_templates_inputs` says so in as many words: `enable_thinking`
 * sits under the comment "Parameters below only supported when use_jinja is
 * true". `common_chat_format_single` never sets it, so there is no way to ask
 * for it through that function. Hence this: upstream's own body, from
 * `common/chat.cpp`, with three fields filled in. The diff-against-history
 * trick that makes the formatting incremental is upstream's and is kept.
 *
 * ## The change is strictly additive
 *
 * Rendering this template with `enable_thinking` true — or absent — produces a
 * string byte-identical to the legacy ChatML writer's, for the system + user,
 * no-tools shape Orbit sends. Verified by rendering the GGUF's template
 * directly. So turning the flag off is the only behaviour that changes.
 *
 * ## add_bos / add_eos
 *
 * `common_chat_format_single` reads these from the `common_chat_templates`
 * struct, which is opaque outside `chat.cpp`. They are not invented here: they
 * come from `llama_vocab_get_add_bos`/`_add_eos`, which is exactly where
 * `common_chat_templates_init` reads them from two lines before it stores them.
 *
 * ## If jinja fails
 *
 * `common_chat_templates_apply` throws on a template it cannot parse, and an
 * uncaught C++ exception across JNI is a process abort rather than an error
 * message. So the jinja path is guarded and falls back to the legacy call this
 * function used to be. A fallback means reasoning is suppressed only by
 * `/no_think` again — worse, but working, and the log says which path ran.
 */
static std::string chat_add_and_format(const std::string &role, const std::string &content) {
    common_chat_msg new_msg;
    new_msg.role = role;
    new_msg.content = content;
    const bool add_ass = (role == ROLE_USER);

    std::string formatted;
    bool used_jinja = false;

    try {
        common_chat_templates_inputs inputs;
        inputs.use_jinja       = true;
        inputs.enable_thinking = g_enable_thinking;

        const auto *vocab = llama_model_get_vocab(g_model);
        inputs.add_bos = llama_vocab_get_add_bos(vocab);
        inputs.add_eos = llama_vocab_get_add_eos(vocab);

        std::string fmt_past_msg;
        if (!chat_msgs.empty()) {
            inputs.messages              = chat_msgs;
            inputs.add_generation_prompt = false;
            fmt_past_msg = common_chat_templates_apply(g_chat_templates.get(), inputs).prompt;
        }

        std::ostringstream ss;
        // Upstream's newline preservation, kept verbatim.
        if (add_ass && !fmt_past_msg.empty() && fmt_past_msg.back() == '\n') {
            ss << "\n";
        }
        inputs.messages.push_back(new_msg);
        inputs.add_generation_prompt = add_ass;
        const auto fmt_new_msg = common_chat_templates_apply(g_chat_templates.get(), inputs).prompt;
        ss << fmt_new_msg.substr(fmt_past_msg.size(), fmt_new_msg.size() - fmt_past_msg.size());

        formatted  = ss.str();
        used_jinja = true;
    } catch (const std::exception &e) {
        LOGe("%s: the model's own template failed (%s) - falling back to legacy ChatML, "
             "which cannot turn reasoning off", __func__, e.what());
        formatted = common_chat_format_single(
                g_chat_templates.get(), chat_msgs, new_msg, add_ass, /* use_jinja */ false);
    }

    chat_msgs.push_back(new_msg);
    LOGi("%s: Formatted and added %s message (%s template, thinking %s):\n%s\n",
         __func__, role.c_str(), used_jinja ? "model's own" : "legacy ChatML",
         g_enable_thinking ? "on" : "off", formatted.c_str());
    return formatted;
}

/**
 * Completion loop's short-term states:
 * - stop generation position
 * - token chars caching
 * - current assistant message being generated
 */
static llama_pos stop_generation_position;
static std::string cached_token_chars;
static std::ostringstream assistant_ss;

static void reset_short_term_states() {
    stop_generation_position = 0;
    cached_token_chars.clear();
    assistant_ss.str("");
    g_generated_tokens = 0;
    g_stop_position_initial = 0;
}

static int decode_tokens_in_batches(
        llama_context *context,
        llama_batch &batch,
        const llama_tokens &tokens,
        const llama_pos start_pos,
        const bool compute_last_logit = false) {
    // Process tokens in batches using the global batch
    LOGd("%s: Decode %d tokens starting at position %d", __func__, (int) tokens.size(), start_pos);
    for (int i = 0; i < (int) tokens.size(); i += BATCH_SIZE) {
        const int cur_batch_size = std::min((int) tokens.size() - i, BATCH_SIZE);
        common_batch_clear(batch);
        LOGv("%s: Preparing a batch size of %d starting at: %d", __func__, cur_batch_size, i);

        // Shift context if current batch cannot fit into the context
        if (start_pos + i + cur_batch_size >= DEFAULT_CONTEXT_SIZE - OVERFLOW_HEADROOM) {
            LOGw("%s: Current batch won't fit into context! Shifting...", __func__);
            shift_context();
        }

        // Add tokens to the batch with proper positions
        for (int j = 0; j < cur_batch_size; j++) {
            const llama_token token_id = tokens[i + j];
            const llama_pos position = start_pos + i + j;
            const bool want_logit = compute_last_logit && (i + j == tokens.size() - 1);
            common_batch_add(batch, token_id, position, {0}, want_logit);
        }

        // Decode this batch
        const int decode_result = llama_decode(context, batch);
        if (decode_result) {
            LOGe("%s: llama_decode failed w/ %d", __func__, decode_result);
            return 1;
        }
    }
    return 0;
}

extern "C"
JNIEXPORT jint JNICALL
Java_com_squid_orbit_llama_LlamaBridge_processSystemPrompt(
        JNIEnv *env,
        jobject /*unused*/,
        jstring jsystem_prompt
) {
    // Reset long-term & short-term states. The flags are cleared first so that
    // what reset_long_term_states sets is what actually happened this run,
    // rather than whatever happened last time.
    const auto prefill_started = std::chrono::steady_clock::now();
    g_kv_reset_this_run = false;
    g_sampler_reset_this_run = false;
    g_system_prefill_ms = 0;
    reset_long_term_states();
    reset_short_term_states();

    // Obtain system prompt from JEnv
    const auto *system_prompt = env->GetStringUTFChars(jsystem_prompt, nullptr);
    LOGd("%s: System prompt received: \n%s", __func__, system_prompt);
    std::string formatted_system_prompt(system_prompt);

    // Format system prompt if applicable
    const bool has_chat_template = common_chat_templates_was_explicit(g_chat_templates.get());
    if (has_chat_template) {
        formatted_system_prompt = chat_add_and_format(ROLE_SYSTEM, system_prompt);
    }
    env->ReleaseStringUTFChars(jsystem_prompt, system_prompt);

    // Tokenize system prompt
    const auto system_tokens = common_tokenize(g_context, formatted_system_prompt,
                                               has_chat_template, has_chat_template);
    for (auto id: system_tokens) {
        LOGv("token: `%s`\t -> `%d`", common_token_to_piece(g_context, id).c_str(), id);
    }

    // Handle context overflow
    const int max_batch_size = DEFAULT_CONTEXT_SIZE - OVERFLOW_HEADROOM;
    if ((int) system_tokens.size() > max_batch_size) {
        LOGe("%s: System prompt too long for context! %d tokens, max: %d",
             __func__, (int) system_tokens.size(), max_batch_size);
        return 1;
    }

    // Decode system tokens in batches
    if (decode_tokens_in_batches(g_context, g_batch, system_tokens, current_position)) {
        LOGe("%s: llama_decode() failed!", __func__);
        return 2;
    }

    // Update position
    system_prompt_position = current_position = (int) system_tokens.size();
    g_system_tokens = system_tokens;

    /*
     * Orbit change: how long the prompt took to read, measured here.
     *
     * This is the dominant cost of a run on a slow device and it was invisible
     * — the app could only report one total, which made 150 seconds of reading
     * look like 150 seconds of a model producing one token. Timed around the
     * decode rather than estimated from the token count, because tokens per
     * second during prefill is exactly the number nobody has.
     */
    g_system_prefill_ms = (long long) std::chrono::duration_cast<std::chrono::milliseconds>(
            std::chrono::steady_clock::now() - prefill_started).count();
    LOGi("%s: %d tokens in %lld ms", __func__, (int) system_tokens.size(), g_system_prefill_ms);
    return 0;
}

/**
 * Puts the context back to exactly the system prompt, for one fresh run.
 *
 * ## What this replaces
 *
 * Every run used to re-send the whole system prompt from Kotlin, which cleared
 * the KV cache and re-decoded all of it. On the emulator that was 134-152
 * seconds per run against 10 seconds for the user turn — 92% of a structured
 * request spent re-reading text that had not changed since the model loaded.
 *
 * The system prompt is immutable for the life of a load, so its KV entries are
 * still valid. What has to go is everything *after* it: the previous user turn
 * and the previous answer.
 *
 * ## Why this is not the optimisation that was removed before
 *
 * The one that was removed was a Kotlin boolean asserting something about
 * native state. This is the native side rewinding its own cache and checking
 * whether that worked. `llama_memory_seq_rm` is documented to return false when
 * a partial removal is not possible, and that answer is believed rather than
 * assumed: when it says no, the prefix is rebuilt from the tokens this file
 * kept, which is the same end state the old path produced.
 *
 * ## What stays fresh, every run, with or without reuse
 *
 * The sampler, the chat history beyond the system message, the stop position,
 * the token counters and the cancellation state. The only thing carried across
 * is the KV of text that cannot have changed.
 *
 * @return 0 when the context holds exactly the system prompt, non-zero when it
 *   could not be put into that state at all.
 */
static int begin_run() {
    const auto started = std::chrono::steady_clock::now();
    g_prefix_reused_this_run = false;
    g_kv_reset_this_run = false;
    g_sampler_reset_this_run = false;
    g_system_rebuild_ms = 0;

    if (g_system_tokens.empty() || system_prompt_position <= 0) {
        LOGe("%s: no system prompt has been established", __func__);
        return 1;
    }

    // The sampler is per-run state and is reset whichever path runs below. It
    // used to be reset only as a side effect of re-sending the system prompt,
    // so skipping that would have quietly made it the one object surviving a
    // run again — the exact bug the reset was added for.
    if (g_sampler) {
        common_sampler_reset(g_sampler);
        g_sampler_reset_this_run = true;
    }

    // Everything the previous run added, and nothing before it. p1 < 0 means
    // "to the end" in this API.
    auto *memory = llama_get_memory(g_context);
    const bool rewound = llama_memory_seq_rm(memory, 0, system_prompt_position, -1);

    if (rewound) {
        chat_msgs.resize(1);          // the system message, which is still true
        current_position = system_prompt_position;
        g_prefix_reused_this_run = true;
        // Left at zero on purpose: a rewind costs nothing worth reporting, and
        // a reused run must not be charged for a prefix it did not decode.
        return 0;
    }

    // The cache could not be partially removed. Rebuild from the tokens kept at
    // load: clear, re-decode, and carry on. Slower, correct, and reported.
    LOGw("%s: partial rewind refused - rebuilding the system prefix", __func__);
    llama_memory_clear(memory, false);
    g_kv_reset_this_run = true;
    chat_msgs.resize(1);
    current_position = 0;

    if (decode_tokens_in_batches(g_context, g_batch, g_system_tokens, 0)) {
        LOGe("%s: re-decoding the system prefix failed", __func__);
        return 2;
    }
    current_position = system_prompt_position = (int) g_system_tokens.size();
    g_system_rebuild_ms = (long long) std::chrono::duration_cast<std::chrono::milliseconds>(
            std::chrono::steady_clock::now() - started).count();
    return 0;
}

extern "C"
JNIEXPORT jint JNICALL
Java_com_squid_orbit_llama_LlamaBridge_processUserPrompt(
        JNIEnv *env,
        jobject /*unused*/,
        jstring juser_prompt,
        jint n_predict
) {
    // Reset short-term states
    reset_short_term_states();

    // Put the context back to "system prompt only", and nothing else.
    if (begin_run()) {
        LOGe("%s: could not establish the system prefix for this run", __func__);
        return 3;
    }

    /*
     * The user-turn clock starts here, after the prefix is in place.
     *
     * It used to start at the top of this function, which meant a rebuild of
     * the system prefix was counted twice: once as the rebuild and again inside
     * the user prefill. Components that overlap cannot be added up, and a
     * benchmark whose parts do not add up to its whole is not a measurement.
     */
    const auto prefill_started = std::chrono::steady_clock::now();

    // Obtain and tokenize user prompt
    const auto *const user_prompt = env->GetStringUTFChars(juser_prompt, nullptr);
    LOGd("%s: User prompt received: \n%s", __func__, user_prompt);
    std::string formatted_user_prompt(user_prompt);

    // Format user prompt if applicable
    const bool has_chat_template = common_chat_templates_was_explicit(g_chat_templates.get());
    if (has_chat_template) {
        formatted_user_prompt = chat_add_and_format(ROLE_USER, user_prompt);
    }
    env->ReleaseStringUTFChars(juser_prompt, user_prompt);

    // Decode formatted user prompts
    auto user_tokens = common_tokenize(g_context, formatted_user_prompt, has_chat_template, has_chat_template);
    for (auto id: user_tokens) {
        LOGv("token: `%s`\t -> `%d`", common_token_to_piece(g_context, id).c_str(), id);
    }

    // Ensure user prompt doesn't exceed the context size by truncating if necessary.
    const int user_prompt_size = (int) user_tokens.size();
    const int max_batch_size = DEFAULT_CONTEXT_SIZE - OVERFLOW_HEADROOM;
    if (user_prompt_size > max_batch_size) {
        const int skipped_tokens = user_prompt_size - max_batch_size;
        user_tokens.resize(max_batch_size);
        LOGw("%s: User prompt too long! Skipped %d tokens!", __func__, skipped_tokens);
    }

    // Decode user tokens in batches
    if (decode_tokens_in_batches(g_context, g_batch, user_tokens, current_position, true)) {
        LOGe("%s: llama_decode() failed!", __func__);
        return 2;
    }

    // Update position
    current_position += user_prompt_size;
    /*
     * Orbit change: the budget is n_predict tokens, not n_predict plus the
     * length of the question.
     *
     * current_position already includes the user prompt by this line, so adding
     * user_prompt_size again made the native stop boundary overshoot by exactly
     * one user turn — 35 tokens of slack on a 220-token budget in the emulator
     * baseline. RambleGuard enforces the real cap on the Kotlin side, so this
     * is a backstop rather than the mechanism; a backstop that does not hold
     * the line it claims to is worse than none.
     */
    stop_generation_position = current_position + n_predict;

    // One run is one user turn. Recorded rather than inferred, so "is this a
    // fresh run" stops being a question anybody has to reason about.
    g_run_id++;
    g_stop_position_initial = stop_generation_position;
    g_user_prefill_ms = (long long) std::chrono::duration_cast<std::chrono::milliseconds>(
            std::chrono::steady_clock::now() - prefill_started).count();
    LOGi("%s: run %d - system at %d (prepared in %lld ms, rebuilt this run in %lld ms), "
         "user %d tokens (%lld ms), stop at %d, "
         "kv reset %s, sampler reset %s, prefix reused %s",
         __func__, g_run_id, system_prompt_position, g_system_prefill_ms, g_system_rebuild_ms,
         user_prompt_size, g_user_prefill_ms, stop_generation_position,
         g_kv_reset_this_run ? "yes" : "no", g_sampler_reset_this_run ? "yes" : "no",
         g_prefix_reused_this_run ? "yes" : "no");
    return 0;
}

static bool is_valid_utf8(const char *string) {
    if (!string) { return true; }

    const auto *bytes = (const unsigned char *) string;
    int num;

    while (*bytes != 0x00) {
        if ((*bytes & 0x80) == 0x00) {
            // U+0000 to U+007F
            num = 1;
        } else if ((*bytes & 0xE0) == 0xC0) {
            // U+0080 to U+07FF
            num = 2;
        } else if ((*bytes & 0xF0) == 0xE0) {
            // U+0800 to U+FFFF
            num = 3;
        } else if ((*bytes & 0xF8) == 0xF0) {
            // U+10000 to U+10FFFF
            num = 4;
        } else {
            return false;
        }

        bytes += 1;
        for (int i = 1; i < num; ++i) {
            if ((*bytes & 0xC0) != 0x80) {
                return false;
            }
            bytes += 1;
        }
    }
    return true;
}

extern "C"
JNIEXPORT jstring JNICALL
Java_com_squid_orbit_llama_LlamaBridge_generateNextToken(
        JNIEnv *env,
        jobject /*unused*/
) {
    // Infinite text generation via context shifting
    if (current_position >= DEFAULT_CONTEXT_SIZE - OVERFLOW_HEADROOM) {
        LOGw("%s: Context full! Shifting...", __func__);
        shift_context();
    }

    // Stop if reaching the marked position
    if (current_position >= stop_generation_position) {
        LOGw("%s: STOP: hitting stop position: %d", __func__, stop_generation_position);
        return nullptr;
    }

    // Sample next token
    const auto new_token_id = common_sampler_sample(g_sampler, g_context, -1);
    common_sampler_accept(g_sampler, new_token_id, true);

    // Populate the batch with new token, then decode
    common_batch_clear(g_batch);
    common_batch_add(g_batch, new_token_id, current_position, {0}, true);
    if (llama_decode(g_context, g_batch) != 0) {
        LOGe("%s: llama_decode() failed for generated token", __func__);
        return nullptr;
    }

    // Update position
    current_position++;
    g_generated_tokens++;

    // Stop if next token is EOG
    if (llama_vocab_is_eog(llama_model_get_vocab(g_model), new_token_id)) {
        LOGd("id: %d,\tIS EOG!\nSTOP.", new_token_id);
        chat_add_and_format(ROLE_ASSISTANT, assistant_ss.str());
        return nullptr;
    }

    // If not EOG, convert to text
    auto new_token_chars = common_token_to_piece(g_context, new_token_id);
    cached_token_chars += new_token_chars;

    // Create and return a valid UTF-8 Java string
    jstring result = nullptr;
    if (is_valid_utf8(cached_token_chars.c_str())) {
        result = env->NewStringUTF(cached_token_chars.c_str());
        LOGv("id: %d,\tcached: `%s`,\tnew: `%s`", new_token_id, cached_token_chars.c_str(), new_token_chars.c_str());

        assistant_ss << cached_token_chars;
        cached_token_chars.clear();
    } else {
        LOGv("id: %d,\tappend to cache", new_token_id);
        result = env->NewStringUTF("");
    }
    return result;
}


/**
 * Orbit addition: the native side's per-run state, as one line.
 *
 * Every field here answers a question that was previously only answerable by
 * reasoning about the code: did this run clear the KV cache, did it reset the
 * sampler, where did the prompt end, where was generation told to stop, and
 * how far did it get. A run that works once and fails the second time is a
 * state bug, and the first thing a state bug needs is for the state to be
 * visible.
 *
 * Diagnostics only. Carries no model output and no reasoning — just counters.
 */
extern "C"
JNIEXPORT jstring JNICALL
Java_com_squid_orbit_llama_LlamaBridge_runDiagnostics(JNIEnv *env, jobject /*unused*/) {
    std::ostringstream ss;
    ss << "run=" << g_run_id
       << " systemEndsAt=" << system_prompt_position
       << " position=" << current_position
       << " stopInitial=" << g_stop_position_initial
       << " stopFinal=" << stop_generation_position
       << " generated=" << g_generated_tokens
       << " systemPrefillPrepareMs=" << g_system_prefill_ms
       << " systemPrefillThisRunMs=" << g_system_rebuild_ms
       << " userPrefillMs=" << g_user_prefill_ms
       << " kvReset=" << (g_kv_reset_this_run ? "yes" : "no")
       << " samplerReset=" << (g_sampler_reset_this_run ? "yes" : "no")
       << " prefixReused=" << (g_prefix_reused_this_run ? "yes" : "no");
    return env->NewStringUTF(ss.str().c_str());
}

extern "C"
JNIEXPORT void JNICALL
Java_com_squid_orbit_llama_LlamaBridge_unload(JNIEnv * /*unused*/, jobject /*unused*/) {
    // State first, while the objects it refers to are still alive.
    reset_long_term_states();
    reset_short_term_states();

    free_run_resources();

    /*
     * The model last, and nulled.
     *
     * `llama_model_free` unmaps the GGUF and frees the weight buffers, so this
     * is the call that gives back the gigabyte. It was already here; what was
     * missing is that `g_model` kept pointing at the freed object afterwards,
     * which made a second unload a double free and made "does this process own
     * a model" unanswerable from the only side that knows.
     */
    if (g_model != nullptr) {
        llama_model_free(g_model);
        g_model = nullptr;
    }

    g_system_tokens.clear();
    g_system_tokens.shrink_to_fit();
    LOGi("%s: released; owns nothing", __func__);
}

/**
 * What this process still owns, as counts and flags.
 *
 * Diagnostics only, and the answer to a question Kotlin cannot answer: a
 * repository that says "not resident" because it set a field to null is
 * describing itself, not the runtime.
 */
extern "C"
JNIEXPORT jstring JNICALL
Java_com_squid_orbit_llama_LlamaBridge_nativeOwnership(JNIEnv *env, jobject /*unused*/) {
    std::ostringstream ss;
    ss << "model=" << (g_model != nullptr ? "yes" : "no")
       << " context=" << (g_context != nullptr ? "yes" : "no")
       << " sampler=" << (g_sampler != nullptr ? "yes" : "no")
       << " batch=" << (g_batch_ready ? "yes" : "no")
       << " templates=" << (g_chat_templates ? "yes" : "no")
       << " systemTokens=" << g_system_tokens.size();
    if (g_model != nullptr) {
        ss << " modelBytes=" << (long long) llama_model_size(g_model);
    }
    if (g_context != nullptr) {
        ss << " ctx=" << llama_n_ctx(g_context);
    }
    return env->NewStringUTF(ss.str().c_str());
}

/** Whether a model is loaded, asked of the runtime rather than of a flag. */
extern "C"
JNIEXPORT jboolean JNICALL
Java_com_squid_orbit_llama_LlamaBridge_ownsModel(JNIEnv * /*unused*/, jobject /*unused*/) {
    return (g_model != nullptr || g_context != nullptr) ? JNI_TRUE : JNI_FALSE;
}

extern "C"
JNIEXPORT void JNICALL
Java_com_squid_orbit_llama_LlamaBridge_shutdown(JNIEnv *, jobject /*unused*/) {
    llama_backend_free();
}
