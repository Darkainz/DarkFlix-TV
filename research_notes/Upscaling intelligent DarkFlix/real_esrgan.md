# Real-ESRGAN feasibility for DarkFlix TV

Research snapshot: 19 December 2026. Scope: technical fit for the Kotlin/Media3 Android TV app; no implementation or code changes were made.

## What the official Real-ESRGAN project provides and Android deployment path

### Takeaway

The main `xinntao/Real-ESRGAN` repository is a PyTorch research/inference project with pretrained `.pth` image-restoration models and Python image/video scripts—not an Android SDK, Android app, or turnkey live-playback effect. The project also links an NCNN/Vulkan implementation, but that is a separate image-file command-line executable family; Android deployment would still require native app integration, model/runtime packaging and a compatible Android inference path (ncnn is a plausible one, not a plug-in already wired to Media3).

### Cited Findings

- The official README lists Python >=3.7 and PyTorch >=1.7 dependencies; its main inference entry point loads BasicSR/PyTorch architecture and weights, consumes files/folders, and writes result images. Its video script is a separate Python/FFmpeg pipeline. [Official README](https://github.com/xinntao/Real-ESRGAN/blob/master/README.md) · [inference_realesrgan.py](https://github.com/xinntao/Real-ESRGAN/blob/master/inference_realesrgan.py) · [inference_realesrgan_video.py](https://github.com/xinntao/Real-ESRGAN/blob/master/inference_realesrgan_video.py)
- The model zoo includes general-scene x4/x2 models, an anime-image model, a smaller general x4 model usable at x1–x3, and an anime-video x4 model usable at x1–x3. “Anime video” describes its trained use case; it does not mean the repository supplies a real-time Android video-processing component. [Official model zoo](https://github.com/xinntao/Real-ESRGAN/blob/master/docs/model_zoo.md)
- The official anime-video guide’s NCNN path explicitly extracts video to PNG frames with FFmpeg, runs the image executable against the frame directory, then merges enhanced frames back into a video. The Python video script similarly reads frames, calls image enhancement per frame, and writes encoded output. These are batch/offline workflows, not a Media3 playback integration. [Anime video guide](https://github.com/xinntao/Real-ESRGAN/blob/master/docs/anime_video_model.md) · [video inference source](https://github.com/xinntao/Real-ESRGAN/blob/master/inference_realesrgan_video.py)
- The official `Real-ESRGAN-ncnn-vulkan` repo identifies itself as an ncnn implementation, documents an executable accepting image files/directories and options including tile size, and lists “add guidance for ncnn model conversion” as TODO. The main README describes portable Windows/Linux/macOS executables and says they include binaries and models; it does not document an Android app/library binding or live video API. [Real-ESRGAN-ncnn-vulkan](https://github.com/xinntao/Real-ESRGAN-ncnn-vulkan) · [main README, portable NCNN usage](https://github.com/xinntao/Real-ESRGAN/blob/master/README.md)
- ncnn itself is a mobile/embedded/desktop inference framework with CPU and Vulkan backends; its project documentation describes PyTorch/ONNX/Caffe conversion through pnnx and includes Android builds. This makes ncnn a technically plausible native Android runtime, but it does not establish that the Real-ESRGAN desktop executable or weights can simply be dropped into this app. [ncnn README](https://github.com/Tencent/ncnn/blob/master/README.md) · [ncnn Android build instructions](https://github.com/Tencent/ncnn/wiki/how-to-build#build-for-android)
- Android’s NNAPI is an inference API available since Android 8.1, but is deprecated as of Android 15. Android directs developers toward alternatives such as LiteRT/TensorFlow Lite and its GPU runtime; it also warns that NNAPI may fall back to CPU when no specialized driver is present. NNAPI would therefore not be the automatic default choice for this new work. [Android NNAPI docs](https://developer.android.com/ndk/guides/neuralnetworks) · [NNAPI migration guide](https://developer.android.com/ndk/guides/neuralnetworks/migration-guide)
- Media3 supports custom GL shader video effects for ExoPlayer previews (`setVideoEffects`). This is a playback effect seam, not an adapter for PyTorch weights or an inference runtime. [Media3 Transformer/effects guide](https://developer.android.com/media/media3/transformer/transformations)
- The current DarkFlix player code uses `ExoPlayer.Builder(...).build()` and Media3 `PlayerView`; no custom frame-processing pipeline was found in the inspected player integration. [DarkFlix PlayerEngine.kt](../../app/src/main/kotlin/com/darkflix/tv/ui/player/PlayerEngine.kt) · [DarkFlix PlayerScreen.kt](../../app/src/main/kotlin/com/darkflix/tv/ui/player/PlayerScreen.kt)

### Inferences

- A viable Android prototype would need a deliberately chosen model-format/runtime route: e.g. convert a supported model to ncnn `.param`/`.bin`, compile/package ncnn for the targeted Android ABIs, and invoke it through JNI. Vulkan acceleration would be conditional on the target device’s usable Vulkan driver and ncnn support; retain a CPU path for correctness/fallback, but do not assume CPU throughput is playback-capable.
- Alternatively, a PyTorch-to-LiteRT/TFLite conversion and GPU delegate path might be investigated, but model operator compatibility, conversion accuracy, supported delegate ops, texture/buffer handoff, and TV GPU behavior would all need validation. The repository does not certify that route.
- For a live player, the engineering problem is larger than “run the model”: decoded-frame acquisition, YUV/RGB conversion, inference, output-buffer ownership, presentation synchronization, and subtitles/overlays all have to fit in the playback pipeline. Neither cited Real-ESRGAN repository supplies that Kotlin/Media3 integration.

### Gaps

- No official repository source establishes an Android-ready Real-ESRGAN AAR, Android TV sample, Media3 effect adapter, NNAPI/LiteRT-exported model, or Android runtime benchmark. The ncnn Android docs establish platform capability, not a tested Real-ESRGAN-on-TV build.
- The main repo and model docs do not provide model FLOPs or Android TV performance estimates; no target TV/SoC was specified. Therefore runtime selection and feasibility need a device-specific prototype, not extrapolation from PC executables or phone-class claims.

## Playback throughput, memory, thermals and quality risks

### Takeaway

Continuous enhancement is a hard per-frame deadline problem, and Real-ESRGAN is materially heavier than display scaling: the model computes learned features, while x4 output has 16 times the input pixel count. For 30 fps the entire decode-to-display enhancement path has at most 33.3 ms per frame; at 60 fps it has 16.7 ms. Public sources reviewed do not quantify Real-ESRGAN throughput on Android TV, so no frame-rate claim is supportable without sustained tests on the actual minimum-spec hardware.

### Cited Findings

- The official models include RRDBNet configurations with 23 residual-in-residual dense blocks for the general x4 model and six for the anime image model, plus a smaller VGG-style 16-convolution anime-video network and 32-convolution small general model. The latter is explicitly described as consuming fewer GPU memory and time, with reduced deblur/denoise strength. This is a relative model-size clue, not a throughput guarantee. [Official inference model definitions](https://github.com/xinntao/Real-ESRGAN/blob/master/inference_realesrgan.py) · [model zoo](https://github.com/xinntao/Real-ESRGAN/blob/master/docs/model_zoo.md)
- The Python inference interface offers tiling; its README advises smaller tile sizes when CUDA runs out of memory. The NCNN README says smaller tiles reduce GPU memory use, and its load/process/save worker counts trade GPU memory use against processing concurrency. [Python inference README](https://github.com/xinntao/Real-ESRGAN/blob/master/README.md) · [NCNN implementation README](https://github.com/xinntao/Real-ESRGAN-ncnn-vulkan/blob/master/README.md)
- At x4, output width and height are each multiplied by four, so output pixel count is 16x. Calculated packed RGBA8 output-buffer sizes for a single surface: 720p input (1280×720) → 5120×2880 output ≈56.25 MiB; 1080p (1920×1080) → 7680×4320 output ≈126.6 MiB. These are arithmetic estimates for one output buffer only—not measured model memory. Actual transient use also includes decoded input, intermediate activations, staging/copy buffers, and any frames in flight; fp16/fp32 tensor storage differs from RGBA8 surface storage.
- The Android NNAPI guidance notes that neural inference can increase power use and that model/application size and hardware availability require consideration. Android thermal documentation states sustained high performance is limited by device thermal design, and performance can be throttled; it recommends monitoring thermal state and adapting workload. [Android NNAPI guidance](https://developer.android.com/ndk/guides/neuralnetworks) · [Android thermal guidance](https://developer.android.com/games/optimize/adpf/thermal)
- Android NNAPI may distribute inference to available CPU/GPU/DSP/NPU only through appropriate runtime/driver support and otherwise uses CPU; NNAPI is deprecated in Android 15. [NNAPI runtime docs](https://developer.android.com/ndk/guides/neuralnetworks) · [migration guide](https://developer.android.com/ndk/guides/neuralnetworks/migration-guide)
- The official video workflow processes each frame independently through `upsampler.enhance(...)` and serializes output; it is not evidence of temporal-model processing or bounded real-time queueing. [Official video inference code](https://github.com/xinntao/Real-ESRGAN/blob/master/inference_realesrgan_video.py)

### Inferences

- A 1080p-to-4K x4 pipeline is the highest-risk case: more compute per input pixel, large output/activation working sets, and a costly path to get decoded video pixels into the model and enhanced frames back to the display. Tiling can bound working memory but introduces overlap/stitching work and may complicate frame latency; the NCNN tool notes possible tile inconsistencies in its upstream README.
- Frame-rate averages are insufficient. If an enhancement step takes longer than the frame cadence, queues grow, latency increases, and the player must eventually drop/skip work or frames. Workload contention with video decoding, rendering, UI, and other apps may reduce available headroom. Thermal/power effects matter specifically because playback is sustained, unlike a short image benchmark.
- A small still-image buffer could fit while neural activations, multiple in-flight buffers, and transfers do not. Memory should be measured as total app/native/GPU peak under real playback rather than inferred from model-file size.
- The anime-video model is not a general all-content recommendation. Per-frame restoration can plausibly cause temporal shimmer/flicker as details are reconstructed differently across adjacent frames; this should be tested on motion/texture sequences rather than presumed absent from its “video” name.
- A simple GLSL shader is a more plausible first playback experiment: it can operate in Media3’s existing GL video-effect path and avoid model loading/inference, though it still needs profiling and does not synthesize learned detail. Treat it as a sharpening/edge/interpolation enhancement, not equivalent to AI super-resolution. Learned AI could be revisited for a narrow, measured device/content cohort.

### Gaps

- No source reviewed reports FPS, p50/p95 latency, RAM/VRAM, energy draw, thermal throttling or frame drops for Real-ESRGAN on any identified Android TV SoC, at 720p or 1080p. No target model, Android version, output resolution, or frame rate is known.
- Android TV product classes have wide hardware and vendor-driver variation. No single “typical SoC” performance figure can be responsibly applied here.
- The public sources do not quantify the frame-to-frame flicker risk for DarkFlix’s video mix; this remains a quality test requirement, not an asserted measured defect.

## Suitability, prototype and recommendation for DarkFlix phase one

### Takeaway

Real-ESRGAN is a plausible candidate for selected still frames, paused-frame enhancement, or offline processing—especially lower-resolution input and an appropriately small/content-specific model—but is not a defensible first implementation for always-on per-frame TV playback. Start with a low-cost shader quality toggle and retain native playback fallback; run a separate bounded ncnn Android benchmark before considering an AI playback phase.

### Cited Findings

- The upstream project’s primary supported examples are image files/folders; its video workflow is frame extraction/inference/reassembly (NCNN guide) or Python/FFmpeg frame processing. These examples support offline/still use more directly than live playback. [Official anime-video guide](https://github.com/xinntao/Real-ESRGAN/blob/master/docs/anime_video_model.md) · [main README](https://github.com/xinntao/Real-ESRGAN/blob/master/README.md)
- Media3 has a documented custom GL effect path for playback previews. DarkFlix already uses Media3 `ExoPlayer` and `PlayerView`, but inspected player creation contains no custom video effect or external inference pipeline. [Media3 effect guide](https://developer.android.com/media/media3/transformer/transformations) · [DarkFlix PlayerEngine.kt](../../app/src/main/kotlin/com/darkflix/tv/ui/player/PlayerEngine.kt)
- ncnn documents Android builds and CPU/Vulkan inference, offering a route for an isolated Android prototype. Android NNAPI deprecation makes it less attractive as a default new integration, while other runtimes remain possible only after conversion and operator/device validation. [ncnn Android build docs](https://github.com/Tencent/ncnn/wiki/how-to-build#build-for-android) · [NNAPI migration guide](https://developer.android.com/ndk/guides/neuralnetworks/migration-guide)

### Inferences

**Recommended phase one**

1. Ship/test a toggleable, modest Media3 GLSL effect or leave playback at default scaling. Keep the effect bypass easy and do not describe basic sharpening/scaling as AI upscaling.
2. In parallel as a research prototype (not the product default), build an isolated Android ncnn harness for one selected model and real target TV. Begin with pause-frame/still input and representative clips processed offline; compare CPU and Vulkan, validate correct outputs, and record conversion/driver failures. Use `realesr-general-x4v3` as a small general-scene candidate, or `realesr-animevideov3` only if the intended corpus is animation; model suitability and actual compute must be proven on the content/device.
3. If investigating playback, benchmark a full pipeline, not just model invocation: decoded frame acquisition and pixel-format conversion → inference → output/compositing/presentation. Preserve a direct no-AI fallback and avoid unbounded queues; test the existing player’s subtitles/controls/overlays as well as video.

**Benchmark protocol and proposed decision gates (project criteria, not published vendor thresholds)**

- Fix the target list first: actual Android TV boxes/TVs, SoC, Android/driver version, available Vulkan capabilities, supported resolution and frame rates. Run 720p and 1080p inputs against the intended output sizes, multiple representative live-action and animation clips, and baseline playback with no effect / shader effect.
- Record per-stage and end-to-end p50/p95/max frame time; sustained output FPS; missed/late/dropped frames; queue depth and A/V sync; process and GPU/native memory high-water; CPU/GPU utilization; device thermal status/headroom and power draw where measurable. Repeat under realistic playback and after thermal steady state (e.g. a 30-minute soak); cold-start numbers alone do not qualify.
- For a chosen target cadence, use its frame interval as the hard budget (33.3 ms at 30 fps, 16.7 ms at 60 fps). Proposed gate: end-to-end p95 below 80% of that interval (26.7 ms / 13.3 ms respectively) under sustained target conditions, no growing backlog, no material added drops or A/V-sync regression relative to baseline, and peak memory below a pre-agreed app/device budget with margin. These are conservative suggested acceptance criteria, not evidence that Real-ESRGAN meets them.
- Require stability after warm-up/thermal soak, no driver crashes/OOM, a quality review showing net benefit without unacceptable hallucinated detail or temporal instability, and an explicit fallback for unsupported/overloaded devices. Pass only on every device the product proposes to advertise; otherwise restrict it to a smaller named cohort or non-live still/offline mode.

**Decision**

- **First phase:** shader effect / normal hardware display scaling; optional Real-ESRGAN paused-frame or offline demo only.
- **Do not promise:** real-time 720p/1080p on Android TV based on desktop NCNN executables, phone support, model naming, or a single short benchmark.
- **Reconsider continuous playback only if:** Android packaging/conversion works; the exact lower-bound TV hardware sustains end-to-end budgets through thermal soak with acceptable memory/power and frame continuity; and image/video quality is consistently better than baseline. Otherwise, keep AI as an explicitly slower still/offline enhancement.

### Gaps

- The actual Android TV hardware/support floor and supported playback targets must be specified to run a decisive benchmark.
- No Android TV empirical Real-ESRGAN benchmark or conversion/Media3 integration validation was available in the reviewed primary sources.
- The intended balance between upscaling output resolution, latency, quality, app size/downloadable model size, and device eligibility is a product choice that should be resolved before setting final acceptance thresholds.
