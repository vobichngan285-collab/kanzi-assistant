# 蓝星 OCR v0.2.6 — v0.1.11 执行基线恢复版

独立实验应用，versionCode 23。冻结基线 278788ccb5b9e0df81f4ad82ce311307fabde10a。
- Reader.kt 原文件逐字节恢复；检测、裁切、模型、CPU/GPU批次调度、GPU会话管理与故障恢复、识别过滤、输出顺序、诊断同图对比均保持 v0.1.11 逻辑。
- 恢复原版完整OCR结果返回后交付TTS，移除v0.2.3新增的识别器增量回调、GPU发布门槛和24字/220ms缓冲。原版TTS分段与队列不变，保留用户配置的语音引擎、语速及可选过滤。
- 默认智能主阅读区（原版）、DB1600、CPU6、CPU+GPU原宽度尾批CPU、NONE_LOW；已有明确保存的模式设置不强制覆盖。
- 相机入口、原生像素采集、预览、自动去重、点击取消、现有云端AI配置及SSE朗读、诊断界面保持；相机不绘制诊断预览，空图由自动控制层处理。
- 基础离线不执行新增PSS查询、完整取证初始化、额外本地排版和图片快照。仅开启云端或完整取证时对完整结果进行排版；离线云端复测如无排版结果则提交原版阅读顺序文字。完整取证仍有快照和文件写入开销。
- 不新增预热、CPU首批优先、CPU容错或模型修改。真机速度、GPU崩溃是否复现及云端结果必须实测。CI 严格比较Reader和原版执行块，校验11项原始模型和原生库，检查签名。

此前的增量朗读与完整取证实验保留于 v0.2.3～v0.2.5 的 Git 历史和独立发布包。


## v0.2.7 camera-native-trace (diagnostics only)
Base f6d9cbf2ddc44ef60a0372cc7ad11ef2f9243b08. Separate application ID allows side-by-side installation; settings/cache start fresh, so match the failed v0.2.6 configuration before testing. All camera, OCR, UI, TTS, cloud, GPU scheduling, session reuse, original synchronous root diagnostics, and image evidence logic retained. Added original v0.1.13 native stage journal, asynchronous native exit collection, export-time retry and raw Android Tombstone .pb files under gpu-native/ in existing diagnostic ZIP. Added worker wall time, original JNI wall time, post-native work and PSS time to existing GPU batch detail. Original v0.2.6 APK provides every model asset and all native libraries except libocr_mnn_jni.so, rebuilt with v0.1.13 stage-only JNI source against the exact original libMNN.so and pinned MNN headers. No native runtime rebuild, no CPU fallback, no session policy change. Diagnostic timestamps/journal may affect timing slightly; no claim of repaired failure. Raw tombstones can include private process data; explicitly export only. Old clean/clear control retains original behavior (native crash artifacts retained separately for investigation).


## v0.2.9 G925 fresh Kernel experiment (dual queues restored)
Parent 0c4e9aa1475883a39c8e983e69d75fa4f8d04c5f (v0.2.7). Original MNN dual-queue construction and transitions, existing CPU/GPU scheduling, exact width, precision, camera, UI, native forensics and anomaly diagnostics preserved. v0.2.8's 49 completed batches and one SIGSEGV in Mali enqueue after resize/upload demonstrate that single queue is insufficient. On G925 only, cached Program binaries and max work group metadata remain, but KernelWrap no longer returns its cl::Kernel to the recycle pool, and buildKernelWithCache creates a new kernel handle when requested. Existing live execution kernels and same-shape reuse are not forcibly replaced. Per-batch diagnostics report g925_no_kernel_recycle, dual_opencl_queue, kernel_created, kernel_reused, program_cache_hits and misses. No v0.2.8 queue error handling or queue changes carried forward; original v0.2.7 IO diagnostics retained. No GPU/CPU fallback added. Driver object creation/release costs may increase resize latency. This is a hypothesis experiment, not proven fix. Separate package, fresh settings/cache; match v0.2.7 and test actual camera. MNN/JNI rebuilt, original mean patch and all other model/runtime binaries preserved; matching symbols published. Original heavy anomaly diagnostics may still cause long stalls.
