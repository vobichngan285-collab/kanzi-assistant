# 蓝星 MNN 视觉实验室 0.1.6
独立安装包，不覆盖 0.1.5 GGUF 实验、蓝星正式版或稳定 OpenOCR。四种 MNN 模式：A 原生 CPU/KleidiAI OFF，B CPU/KleidiAI ON，C OpenCL 视觉+CPU 语言，D 全 OpenCL。A/B 使用同一 MNN 权重及配置，主要构建差异为 KleidiAI；C/D 使用 B 二进制。原 GGUF B CPU 基线继续由 v0.1.5 提供，未把 GGUF KleidiAI 重编译和 NPU 塞入本包。固定 MNN 源码 c35f14f3ab5cb65094863b9a0e888370b027a670，官方 taobao-mnn/Qwen3-VL-2B-Instruct-MNN 固定 revision 9e49ec71ded22500a997ed0f9961e1e92b85bbc9。所有文件按清单大小和SHA256核验；首次需要下载或多选导入。关闭 HTTP 图像下载支持，推理在本机独立子进程中完成。
档位720/1080/1536/原图；原图默认长边超过2048拒绝，选择token上限后按明确算法预缩放，绝不偷偷降档。视觉Token上限不是 MNN 原生参数，依据 Qwen3-VL 32像素对齐和视觉合并规则在 Java 侧预缩放，日志核对实际 token 数。默认1080、6线程、不额外限制视觉Token、1024输出Token、greedy、async=false、reuse_kv=false。原始图尺寸/提交PNG尺寸/sha256/模型内部对齐尺寸/实际视觉Token逐项记录。单进程，切换后确认旧进程退出再启动；同模式/线程更换图片档位可常驻，重置KV。原生启动、配置、首字、预填充、视觉、生成、进程退出、心跳、内存、TTS队列及回调记录。计时从点击识别开始，不含系统相机快门。
关键取证：在 MNN Pipeline 实际成功 onExecute 调用后累积 backend type 和重算子类别（MatMul/Convolution/Attention/Linear）；记录 OpenCL 设备和驱动；KleidiAI 直接 matmul 调用点计数 dotprod/i8mm/sme/other。统计是运行时调用证据，不是GPU硬件计数器或逐算子耗时；MNN异步提交/包装算子可能影响归属统计，不能把全部CPU辅助操作当失败。GPU重算子计数为0或全GPU语言阶段未观察到CL则标记GPU_NOT_PROVEN，混合CPU重算子标记GPU_MIXED_WITH_CPU_HEAVY，CPU/KleidiAI未观察到调用则标记KLEIDIAI_NOT_OBSERVED。构建时验证独立包名、签名、ELF及KleidiAI符号；真机是否走对应后端、准确率、速度、热启动均未验证。日志默认不含识别正文，可手动开启并分享。诊断插桩本身有少量开销。先用同一张原图，720/1080各测 A、B、C、D；每次先冷启动再连续重复两次。不要把冷启动当热启动。完整日志可通过分享按钮导出。


## v0.1.7 — GPU namespace repair and strict proof

- CPU modes A/B retain the executable transport and model/prompt. GPU C/D load a JNI shared library via a non-exported Android :vlm_gpu service, with optional libOpenCL.so manifest declaration, mirroring the stable OCR worker design. CPU and GPU remain isolated from the UI process.
- Direct OpenCL GPU platform/device preflight, MNN device logging, phase heavy-op proof, and explicit failure if selected GPU phase has zero OpenCL heavy ops. Mixed CPU ops are reported, not hidden. Driver fallback is rejected; no automatic CPU retry.
- 480/720/1080/1536/original resolution options; explicit preload button; repeated same-image requests reuse the loaded runtime. Check PRELOAD_DONE, SERVER_REUSED, BD_CL_PROBE, BD_CL_DEVICE, BD_STRICT_GPU_PASS, BD_ACTUAL, FIRST_TEXT, TTS_ON_START and RESULT. Timing starts at recognition request, not shutter. Service exit code is transport status, not a real OS wait status.
- Model revision/weights unchanged. Test same high-resolution source, same thread and token limits, at least three warm runs per mode. No changes outside the independent MNN experiment and its build workflow. Device verification still required.


## v0.1.8

Fixed certificate signing (repository secret, verified pinned SHA-256; old randomly signed v0.1.7 needs one uninstall). Separate model ZIP release bluestar-mnn-model-9e49ec71; import/export via SAF, seven pinned entries, streamed SHA-256 and length validation, no extraction outside app model directory. GPU NONE+BUFFER (65) and FAST+BUFFER (80) independent of CPU threads; explicit mode logs, separate persistent cache per runtime and tuning, cache save after completed request, build and slow resize timing, real muted same-image warmup. Keep GPU JNI and strict phase checks. No change to stable branches. Test cold vs same-image warm at 480 and 720 first. APK signing/compile and actual device performance require verification.


## v0.1.9 correctness-only experiment

Same package ID, fixed signing certificate, same model revision and compatible ZIP. Version code 4. Default 480 long edge, 6 threads, B CPU+KleidiAI. Six isolated schemes: 1 old greedy/string; 2 original model sampler only; 3 structured image + stepped generation only; 4 high runtime precision only; 5 plain CPU only; 6 official sampler + structured/stepped. Scheme 5 forces A; other schemes use selected backend (use B for controlled comparison). Model process is reloaded when scheme changes; no resolution algorithm, weights or speed tuning changes. Structured API uses official MultimodalPrompt, same image, same instruction, prefill then generate(1); intermediate eop not streamed. Logs actual merged config/sampler, prompt IDs and fingerprint, raw logits finite count/top two/min and selected token for first 32 samples, repeated token streak, bounded output prefix during generation and summary if completed. No anti-repeat postprocessing or fake success. Correctness requires device testing; this is not an official-client byte-identical reproduction.
