# Phase 1 — ARM64 physical-device verification

Fill this in as you go. Everything here needs the phone; none of it can be done
from this session.

Phone: ______________________  Android: ______  SoC: ______________  RAM: ____

---

## 1. Build

- [ ] Phone selected as the Run target in Android Studio (**this is what makes
      it build arm64** — the deployment target decides the ABI)
- [ ] `Build → Clean Project` first
- [ ] Build result: ______________________

## 2. `verify-orbit-ai.ps1`

```
cd $PSScriptRoot
powershell -ExecutionPolicy Bypass -File verify-orbit-ai.ps1
```

Report lands in `_to_delete\orbit-ai-verify.txt`.

- Section 1, arm64-v8a: OpenMP = ______  strip-debug = ______  libomp refs = ____
- Section 3, arm64-v8a: ____ files, ____ MB, orbit-llama = ______
- Section 5 — libomp.so: ______   debug sections: ______   12 libraries: ______
- Final verdict line: ______________________________________________

### Expected packaged arm64 libraries (12)

| | |
|---|---|
| `liborbit-llama.so` | `libggml-cpu-android_armv8.0_1.so` |
| `libllama.so` | `libggml-cpu-android_armv8.2_1.so` |
| `libllama-common.so` | `libggml-cpu-android_armv8.2_2.so` |
| `libggml.so` | `libggml-cpu-android_armv8.6_1.so` |
| `libggml-base.so` | `libggml-cpu-android_armv9.0_1.so` |
| | `libggml-cpu-android_armv9.2_1.so` |
| | `libggml-cpu-android_armv9.2_2.so` |

**`libomp.so` must NOT be among them.**

## 3. Model download

- [ ] Offline AI opens showing **Model not downloaded**
- [ ] Download completes
- [ ] Status reaches **Ready** (Orbit only says Ready after the SHA-256 matches)

Size: 1,282,439,584 bytes
SHA-256: `72c5c3cb38fa32d5256e2fe30d03e7a64c6c79e668ad84057e3bd66e250b24fb`

- Download time: ________  Any failure/resume: ________________________

## 4–5. The three prompts

Structured mode ON, diagnostics ON, run sequentially **without restarting**.

### Run 1 — `aku spend rm50 minyak tadi`

| | |
|---|---|
| Proposal | expense / RM____ / ______________ |
| Output was | |
| Read the prompt in | ____ ms |
| Generated in | ____ ms |
| Total | ____ ms |
| Tokens | |
| Generation speed | ____ tokens/s |
| Reasoning hidden | ____ |
| Stop reason | |
| Run / KV reset / Sampler reset | ____ / ____ / ____ |
| System prompt read in (native) | ____ ms |

Model load time (first Run only, before the above): ________ ms

### Run 2 — `buatkan list barang aku esok nak gi beli ayam ikan sayur`

| | |
|---|---|
| Proposal | list / ayam / ikan / sayur? |
| Output was | |
| Read the prompt in | ____ ms |
| Generated in | ____ ms |
| Total | ____ ms |
| Tokens | |
| Generation speed | ____ tokens/s |
| Reasoning hidden | ____ |
| Stop reason | |
| Run / KV reset / Sampler reset | ____ / ____ / ____ |

### Run 3 — `hari ni aku bench 60kg 8 reps 3 set`

| | |
|---|---|
| Proposal | bench / ____ kg / ____ reps / ____ sets |
| Output was | |
| Read the prompt in | ____ ms |
| Generated in | ____ ms |
| Total | ____ ms |
| Tokens | |
| Generation speed | ____ tokens/s |
| Reasoning hidden | ____ |
| Stop reason | |
| Run / KV reset / Sampler reset | ____ / ____ / ____ |

**Targets:** Output was `BareJson`, Reasoning hidden `0`, stop reason
`Finished when the JSON closed`, Run incrementing 1 → 2 → 3 with both resets
`yes`.

## 6. Stability

- [ ] Sequence 1 → 2 → 3 all correct
- [ ] Repeat the same sequence: runs 4, 5, 6 all correct
- [ ] Stop midway through a run, then immediately run another prompt — works
- [ ] Leave Offline AI, come back, run again — works

Anything truncated, stale or failed: ______________________________________

## 7. Offline

Model installed, then: airplane mode ON, Wi-Fi OFF, mobile data OFF,
force-close Orbit, reopen.

- [ ] Run 1 works offline
- [ ] Run 2 works offline
- [ ] Run 3 works offline

## 8. Device behaviour

| | |
|---|---|
| Phone warm? | |
| Slower after repeated runs? | |
| Orbit crashed? | |
| Process killed by Android? | |
| UI froze during generation? | |
| Model unloaded on leaving Offline AI? | |

Peak memory (Studio Profiler or `adb shell dumpsys meminfo com.squid.orbit`):
________ MB

## 9. Blockers

________________________________________________________________________
