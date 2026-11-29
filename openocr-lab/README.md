# 蓝星 OCR v0.2.19 — GEMM 根因修复与高速拍照验证版

独立安装包（versionCode 36），以 v0.2.6 f6d9cbf2ddc44ef60a0372cc7ad11ef2f9243b08 为 UI、相机、CPU/GPU、TTS 和原版 v0.1.11 执行基线；并非从 v0.2.18 回退开关。正式版不变。
- 将 v0.2.18 第六组 (native mode 12) 通过10轮往返的 ConvBufExecution 修复直接应用到正常推理：每次 resize 按当前形状重选 GEMM / local1x1；退出 GEMM 时清除旧前后处理 kernel、Strassen 状态、临时张量引用和工作尺寸；执行时仅在当前 GEMM 路径运行对应前后处理。无额外同步、读回、重放、资源追踪。
- 继续使用原始双 OpenCL 队列、原始 kernel 回收、内存复用、FP16 NONE_LOW（保留 v0.1.11 ReduceMean FP32 累加修复）、DB1600、CPU6、CPU+GPU原宽度尾批CPU、官方原框默认；保留 OCR / 云端 / 语音设置选项。原始 Camera2 像素、Reader.kt、批次调度、TTS 原样。
- v0.2.7～0.2.18 的附加取证、历史张量重放、额外 clFinish、逐命令检查点、GPU内存/参数追踪、分步 resize、禁用 kernel 回收等不进入此包。v0.1.11 的自动异常重推理、回调读回、临时精度/Session 对照及旧故障 SHA 检查也移除。保留原始轻量 OpenCL 传输计数、命令统计和结果合法性校验；传输异常拒绝输出，合法全空白仅记录标记，不自动重试。去掉每批及每页额外 PSS 查询；原版显式完整图像取证设置仍可主动开启（速度测试不要开启）。
- v0.2.18 验证时 G925 kernel 回收禁用，v0.2.19 恢复上午原版回收，因此必须重新实测真实拍照（预览开/关、连续、不同尺寸）与实际点击到原文/TTS 时间；本次不预先承诺速度或所有历史异常已经消失。
- CI 限定修改文件，验证 Reader、PhoneCamera、CoopCore、原生 JNI 及 v0.1.11 两个 patch 未改动；仅重新构建 MNN 与 JNI，原 APK 模型和其他原生库逐字节核对。保留原始日志导出，不产生巨量实验 TXT。
