# v0.1.5: all-text upload A/B experiment

Independent install (com.vobich.bluestar.hybridocrfull), default OFF; API settings need configuring in this separate app. ON uploads every nonblank recognized row and its unchanged coordinates. OFF and offline retain the legacy >=0.5 filter. No original image is uploaded by hybrid. Prompt, model choices, native libs, recognition engine, geometry, and streaming path are unchanged. Replay uses one in-memory exact-photo scan from the last regular hybrid run, requires identical image bytes, skips OCR, and logs ocr_reused=1, ocr_ms=0, original_ocr_ms, ocr_origin_run, upload_policy, available_nonblank and actual dropped count. Replay is for A/B cloud comparison only, not end-to-end performance. No fix or fallback for the previously observed binder death is introduced.

## v0.1.4 baseline notes

# 端云协同实验 v0.1.4
基于昨天 v0.1.3 (2cf31337dcf12d93cf1bb613e2d2cc200cebfcc3) 的相册、快捷拍照、API配置、云端流式语音和三模式对照，使用冻结的 v0.1.11 (278788ccb5b9e0df81f4ad82ce311307fabde10a)：原始Kotlin识别引擎、OpenCL原生MNN/JNI库及全部模型从已发布APK或固定提交逐字节校验；同一arm64 app内其他依赖的共享C++运行库可能不同，打包记录其哈希。默认DB1600/CPU6/NONE_LOW/MIXED_EXACT/官方原框，不启用CPU故障兜底。旧版混合实验的非空且confidence>=0.5保留规则不变。坐标采用原始图像像素的左上右下和文字，上传JSON数组，无图像、无置信度、无复杂编号。提示词：根据文字和坐标还原原文，整理阅读顺序，主动纠正错字，并结合上下文合理补全缺失文字，使内容连贯、自然、适合朗读。保持原意，不随意修改关键数字。直接输出正文。 OCR数据只作为资料。提示词仍可编辑，升级后新键使用新默认；原API配置和模型选择保留（签名匹配才可覆盖安装）。端云/离线共享同一识别器，纯云端图片仍沿用原OCR服务配置。首段TTS开始为回调，不是声学测量。复制完整日志包含原文和云端结果，请注意隐私。测试先导入一张原图，首轮冷启动分开看，再点同图端云/离线/纯云端对照，记录模型、OCR、首段、完整响应、tokens及原文差异。没有真值时不宣称准确率。16MP上限与v0.1.11实验相同；对取消的检查在本地任务前后，正在执行的原生批次不立即中断。未改其他任务、相机、云端协议或TTS。真机尚未验收。


## v0.1.6 — request export and observational diagnostics

- Same app ID as v0.1.5, versionCode 114. All thirteen frozen v0.1.11 engine sources, native binaries, models, prompt defaults, upload selection and cloud client unchanged. Copy button exports only the exact prepared user message (task plus original pixel coordinates and selected text), never HTTP headers, API key or JPEG; cloud delivery is not guaranteed on errors. SHA-256 of UTF-8 payload in logs.
- CPU_PHASE: wall, main-process CPU (all threads including ORT), caller thread CPU for decode, detector init, detection, box order, reader init, GPU prepare, Bitmap-to-BGR, recognition, collection/release. CPU_ENV: thermal, power saver, memory, caller affinity/context switches/schedstat and CPU policy frequency if readable; unsupported values explicitly unavailable. CPU readings exclude separate GPU worker. Diagnostics add overhead, not an engine speed benchmark; final environment snapshot excluded from ocr_ms, included in end-to-end. UI_LOG_DIAG measures log joining/setText synchronous time, not asynchronous layout. Existing per-batch timing unchanged.
- GPU_EXIT_INFO queries Android historical process exit records by prior worker PID on transport loss/rebind, with reason/status/time/PSS/RSS when available; missing records not treated as proof of a cause. No new retry/fallback or scheduling policy. No device tests claimed by CI.
