# 蓝星 OCR v0.2.10 精确取证实验
父提交 1d34ce4ab3b99b00c78444639eb4e7eb3a633bc3（v0.2.9 故障版）。新独立包名，不覆盖 v0.2.9。
唯一目的：保存相机原始数据、OCR 输入、DB 框、实际 GPU 输入和返回的 compact CTC 输出。默认完整图像取证，原设置仍可关闭。GPU 输入保存发生在原 infer 调用前，输出保存在原解码前；只读取副本，不增加推理、不改变调度和正常结果。写盘、哈希、图片复制会产生额外开销，本版不能直接当作原版性能基准。文件可能因空间限制、图片 writer busy 或异常而跳过，必须检查状态日志。张量预算 256 MiB，全部取证预算检查 1 GiB、剩余空间 256 MiB；并发图片写入可能临时越界。导出后及时清理。原图可能含个人信息，导出前注意隐私。
CPU 对照在设备外使用 cpu_replay.py 及原 v0.2.9 APK 对相同张量运行 ONNX CPU，不参与手机正常识别、不兜底。CPU 一致性不是人工真值。
保留所有 v0.2.9 模型和原生二进制及符号，构建校验 assets/lib 逐项 SHA256 完全一致。保留原生 Tombstone、JNI 记录、双队列、Kernel 隔离机制。


## v0.2.11 Session isolation experiment
Base: v0.2.10 `39c572b85eb27f8a57d949663d758a9a44f05bc4`. Ordinary output, double lanes, native binaries, model assets and precision unchanged. On the first existing anomaly trigger: replay the same target tensor in fresh same-precision sessions using a copied production cache or an empty cache; test three A-B-A shape cycles in the empty-cache session (B is synthetic repacking, not the previous real tensor); log raw CTC IDs and exact-input CPU reference text. Original GPU output is preserved. Diagnostics are not performance benchmarks. No import of the prior diagnostic ZIP is implemented; the next live anomaly supplies the target. No repair is claimed.


## v0.2.12 historical tensor replay
Independent Settings entry and :gpu_replay process, no normal camera/Reader/GpuWorker changes. Import v0.2.10 or later complete ZIP; select archived multi-row all-blank output first, then invalid or missing output, otherwise a labeled control. Validate SHA-256 and NCHW float32, CPU ORT exact input reference, fresh GPU, five identical runs, up to 20 preceding real GPU tensors by archived monotonic timestamps, ten actual different-shape cycles if available, then same-cache and empty-cache fresh interpreter. Uses NONE_LOW and CPU six threads. Isolated cache, no cloud, sequential CPU/GPU (not normal dual lane reproduction). Log is persistent and exportable after process failure. No guarantee of reproducing the original process state or concurrent CPU load; no repair claimed.


## v0.2.13 OpenCL queue lifecycle trace
Pinned MNN and JNI rebuild. Replay-thread-only durable vendor API traces for queue creation, retain/release, finish, buffer reads/writes, kernel enqueue, queue switch and JNI stage. No extra OpenCL calls or numerical changes. Normal OCR does not enable the file trace. Replay TXT export includes queue trace after interruption. Raw q handles and switch wrapper pointers are different identifier types. Trace timing is not benchmark timing, and other threads are not traced. The historical blank and -36 have not been proven to share one root cause.


## v0.2.14 readback synchronization and fail-closed transfer experiment
Replay-only extra clFinish on the actual read queue immediately before each output buffer read (after conversion kernel submission). Logs pre_read_finish actual rc; if it fails, skip vendor read. On ordinary OpenCL and replay JNI, inspect existing transfer counters after resize/upload/run/each host copy before consuming results or updating cache; poison session on nonzero transfer errors and reject output. Poisoned isolated process is deliberately retired, not retried or destructed; export replay TXT after reopening. This is a controlled process exit, not evidence of spontaneous crash. CPU reference for the first two archived prefix tensors; replay sequence and original two queues retained. No additional sync in normal OCR; extra logging/finish perturbs replay timing. A successful read or finite values alone do not prove correct GPU output. No repair claim.


## v0.2.15 isolated shape and command checkpoint experiments
Base final v0.2.14 305a0429ace34f926c27d65b85701a9d53f13b59. Five selectable independent fresh-session trials with append-only report and queue trace: fresh exact B; six A runs then B right-zero-padded to 329 (batch-only); six A then B replicated to 6 rows at width 320 (width-only); exact six A then exact B with checkpoint every 16 OpenCL commands or every command. Synthetic inputs explicitly labeled and compared with same-input CPU. A and B are bound to the archived reproducer. Actual queue comes from vendor kernel/write wrappers. Force checkpoint after upload and after run; ordinary Pipeline::execute checkpoints record original op name/type, command count and raw finish status. Stop on first reported segment error and retire poisoned process using v0.2.14 guard. A checkpoint may perturb timing and successful finish does not prove numerical correctness. Command boundaries are not individual kernels. Fresh Session uses fresh cache, but not guaranteed fresh OS process after successful trial. No changes to normal OCR execution/sync, models, precision, dual queues or app scheduling. No repair claim.
