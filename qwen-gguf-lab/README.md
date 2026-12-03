# 蓝星 X200 Pro 离线视觉实验室 0.1.0

**目标设备：** vivo X200 Pro（V2405A / MT6991，12GB+256GB，Android 16）  
**模型：** Arm 优化 Qwen3-VL-2B-Instruct（Q4_K_M 语言模型 + Q8_0 视觉编码器/投影层）  
**推理：** llama.cpp ARM64，本地 CPU 优化与 Vulkan 对照；不调用云端模型。

## 离线边界

- APK 不提供联网下载模型的功能；必须从手机本地文件导入两份 GGUF。
- 模型推理由手机本机 ARM64 进程执行，图片和问题不会上传到云端。
- APK 保留 Android `INTERNET` 权限，仅用于应用内 `127.0.0.1` 回环 HTTP 接口，让 Java UI 与同一手机上的 llama.cpp 进程通信；网络安全配置只允许该回环地址使用明文 HTTP。代码不包含 Hugging Face、云端 API 或远程推理请求。
- 完成 APK 和两份模型文件下载、导入后，可开启飞行模式进行离线验证。
- 模型文件不打包进 APK，避免生成超过 1.5GB 的安装包；导入时会复制到应用私有目录并校验文件长度和 SHA-256。

## 模型文件

模型仓库：[`Arm/qwen3-vl-2b-instruct-q4-k-m-ggml-llama-cpp-vivo-x300`](https://huggingface.co/Arm/qwen3-vl-2b-instruct-q4-k-m-ggml-llama-cpp-vivo-x300)  
固定模型仓库版本：`52703b1`（构建时解析并记录完整 revision SHA）。

1. 语言模型，Q4_K_M，约 1.11GB：  
   [下载 Qwen__Qwen3-VL-2B-Instruct_llamacpp_optimized.gguf](https://huggingface.co/Arm/qwen3-vl-2b-instruct-q4-k-m-ggml-llama-cpp-vivo-x300/resolve/52703b1/Qwen__Qwen3-VL-2B-Instruct_llamacpp_optimized.gguf)
2. 视觉编码器及投影层，Q8_0，约 445MB：  
   [下载 Qwen__Qwen3-VL-2B-Instruct_llamacpp_optimized_mmproj.gguf](https://huggingface.co/Arm/qwen3-vl-2b-instruct-q4-k-m-ggml-llama-cpp-vivo-x300/resolve/52703b1/Qwen__Qwen3-VL-2B-Instruct_llamacpp_optimized_mmproj.gguf)

两份文件必须来自同一模型仓库版本，不能只导入语言模型。建议手机至少预留 4GB 可用空间。

## 手机操作

1. 安装本实验 APK（包名：`com.vobich.bluestar.qwenoffline`，可与原实验室并存）。
2. 将上述两个 GGUF 文件下载到手机 `Download` 目录。
3. 打开“蓝星离线视觉实验室”，先点“导入语言模型 GGUF”，选择语言模型文件。
4. 再点“导入视觉编码器 GGUF”，选择 mmproj 文件；等待两份文件分别完成 SHA-256 校验。
5. 先选择推理引擎 **B：ARM 优化 CPU**，线程从 4 开始；导入一张图片，使用中文提问。
6. 可在“发送文字（继续当前对话）”中追问，应用保留最近 3 轮图文上下文；点“清空多轮对话”可重置。
7. 确认 CPU 基线可用后，再单独测试 C（Vulkan 视觉 + CPU 语言）和 D（Vulkan 视觉 + Vulkan 语言）。GPU 模式必须通过运行时设备与重算子取证；失败时不会静默回退成 CPU。
8. 下载和导入完成后开启飞行模式，重复图片问答，验证真正断网可用。
9. 如有异常，使用“复制诊断日志”发送日志。日志默认不保存模型回答正文，只有主动勾选后才记录。

## 验收边界

- GitHub Actions 编译、APK 签名和文件校验通过，只证明安装包构建正确，不代表 X200 Pro 真机性能已验收。
- 首轮真机重点记录：模型加载时间、图片与提示词预填充时间、首字延迟、生成 tokens/s、CPU/GPU 实际执行后端、峰值内存、连续运行温度/降频。
- Arm 的公开性能数据来自 vivo X300，不能直接当作 X200 Pro 的性能承诺；本模型仍属于实验验证对象。
- 该 APK 是独立实验包，不修改蓝星正式版、OpenOCR v0.4.8 或既有冻结资产。

---

# 蓝星多模型视觉OCR实验室 0.1.5
仅独立实验分支。正式版与OpenOCR不变。延续 v0.1.4 的固定 llama.cpp 171527522610996f5f0acf12334e185156ca8f44（该版本的多模态文档列有GLM-OCR及HunyuanOCR支持）；保留原CPU二进制和Vulkan构建方法。
- A：原厂 Qwen3-VL-2B Q4_K_M + F16视觉。
- B：同一语言权重 + 原厂Q8_0视觉，单独测视觉量化。
- C：ggml-org/GLM-OCR-GGUF Q8_0 + Q8_0视觉（原模型推荐 Text Recognition:）。
- D：ggml-org/HunyuanOCR-GGUF Q8_0 + Q8_0视觉（提示：请提取图片中的文字内容。）。
每组权重单独下载/导入，固定HF revision、大小及SHA256，复用同名已校验Qwen语言权重；切换运行前释放旧server。保留CPU/Vulkan切换、线程数、图像长边、视觉token预算和流式TTS。C/D默认贪心，A/B保留前版默认采样，亦可统一选贪心。Qwen专用模板审计只在A/B执行。新记录输入图片SHA256及模型ID、首字、TTS入队/回调、总耗时、内存及可选识别正文（默认关闭，用户可开启并手动复制日志）。先关闭自动识别，选定同一图像，对每组各做冷启动与复用。先CPU，统一6线程、768长边、512视觉预算作为初始对照，再用1024/1536或原厂默认视觉预算检查小字；不同架构实际视觉token可能不同。空白/价目表/书页需分别核对。新模型未做真机验证，发布仅证明构建及APK校验；历史host正确性报告只对应A组，不可视为C/D验收。暂不集成MNN/联发科NPU；须独立验证模型转换、设备驱动与输出一致性。仍为CI调试签名，跨构建覆盖安装不保证；保留公共目录权重文件。模型权重不嵌入APK，首次下载需网络，识别使用本地回环服务器。

# 蓝星千问视觉实验室 0.1.3 综合对照版
独立实验包。原厂 Qwen3-VL-2B-Instruct-GGUF Q4_K_M 与 FP16 mmproj，权重清单直接复用已通过的 Actions 46450615895。固定 llama.cpp 171527522610996f5f0acf12334e185156ca8f44；CPU 4/6/8线程、原图或长边1536/1024/768、单轮请求、常驻本机服务和流式TTS。模型单独下载或导入并校验SHA256。INTERNET权限用于官方权重下载及127.0.0.1随机端口的认证回环服务，推理不使用云端。没有可用的中文离线TTS时只显示文字。首字从识别请求开始计时，不含系统相机快门；TTS开始为系统回调，非扬声器声波。原图JPEG/PNG不主动缩放，模型内部仍会调整尺寸；EXIF及真机启动待验。4096上下文、最大输出可调。APP PSS不包含独立server进程。构建成功不代表真机验证。正式蓝星和OpenOCR不变。

本版仅增加原生批量视觉编码、媒体解码与tokenize、视觉embedding进入LLM的计时，以及Java请求分阶段、HTTP/SSE、主动停止、原生退出码、2秒心跳和内存采样。日志存于应用私有 diagnostics.txt，复制按钮读取最近记录；不记录图片、问题或模型输出正文。native /proc 内存可能因Android权限不可读，明确记为unavailable。仍使用CPU、相同模型、相同上下文与推理参数。日志I/O可能产生少量额外开销。签名仍为CI调试签名，跨构建覆盖安装不保证；请保留公共Download内两份GGUF，通过导入按钮复用。尚未真机验证诊断版。

0.1.2: A通用ARM64，B使用GGML_CPU_ARM_ARCH=armv8.2-a+fp16+dotprod+i8mm。CI检查三个编译特性；A二进制执行HWCAP/HWCAP2探测后才允许B启动。两组相同模型、线程、上下文、输入及采样；切换引擎时重载同一份权重。记录/proc进程累计CPU ticks、minor/major faults（采样差值用于判断），以及视觉图计算每32个计算节点的进度，不是逐节点耗时或百分比。日志开销存在；B是否提速、是否解决视觉停滞，待真机验证。未启用GPU。签名仍为CI调试签名。

0.1.3: 保留A/B引擎，独立选择原厂视觉Token默认/1024/512/256（默认512，可能丢失小字）、原始贪心/官方按任务参数/官方generation_config/实验repeat penalty。官方任务参数来自Qwen/Qwen3-VL-2B-Instruct模型卡；禁用额外min_p，随机种子42用于对照。模板审计检查固定你好模板及特殊token IDs，不改变原厂模板，不记录用户输入。增加标准长文/逐字复述测试与重复段长度。服务器使用Q4与Q8原厂权重做同提示对照，报告原始输出、重复、准确率和结束原因；不将实验报告等同于通用能力验收。手机仍用原有两个模型，无需Q8下载。未引入GPU；真机视觉性能待验。签名仍为CI调试签名，可能需要卸载旧版后导入公共目录权重。

0.1.4：A/B两套CPU引擎从v0.1.3已校验APK原样提取；新增C Vulkan视觉+CPU语言、D Vulkan视觉+Vulkan语言。GPU模式先列举设备，要求Mali/Immortalis及Vulkan0，显式设备分配，禁用自动fit；记录实际视觉图节点和矩阵乘法设备分布，零GPU矩阵乘法拒绝执行。部分算子仍可能由CPU执行，日志必须验证，非承诺全算子GPU。语言模型offload日志保留。Vulkan headers固定v1.4.369，SPIR-V headers实际版本与shader编译器版本记录于vk-build-info.txt。沿用原官方模型、生成参数及v0.1.3 host质量报告，不重跑已完成的服务器CPU对照。GPU速度、准确率、Mali驱动兼容性均需真机验证。