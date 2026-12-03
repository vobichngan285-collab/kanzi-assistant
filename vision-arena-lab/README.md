# BlueStar Vision Arena 0.1.1

蓝星视觉模型擂台：独立 Android 实验包。只做模型横向识别能力测试，不接入蓝星正式版或现有离线版。

## 第一批模型

1. **YOLOE-26n-seg-pf** — Ultralytics prompt-free 目标检测，ONNX Runtime。
2. **YOLOv8s-Worldv2** — Ultralytics open-vocabulary 目标检测，ONNX Runtime。本版本提供同一官方权重的两套提示词对照：原始 86 类基线，以及在原始类别顺序后追加 `can`、`soda can`、`monitor`、`computer monitor` 的 90 类版本。两者不改权重、不改推理阈值。注意：这是 Ultralytics 的 `yolov8s-worldv2`，不是 Tencent/MMYOLO 的 YOLO-World V2.1-S；后者作为后续候选，避免第一轮引入复杂的 MMDetection/MMCV 导出链。
3. **FastVLM-0.5B** — LiteRT-LM 视觉语言模型，采用模型卡 Android 示例后端：CPU 语言后端 + GPU 视觉后端。
4. **Gemma 4 E2B-it** — LiteRT-LM 视觉语言模型，使用 LiteRT-LM EngineConfig 默认值：CPU 后端，visionBackend 不显式覆盖。

权重不打进 APK。YOLOE/YOLOv8s-Worldv2 的 ONNX 文件由 GitHub Actions 单独生成，并作为独立文件放在 Actions 构建产物中（当前 FP32 导出分别约 14.9 MiB、48.1 MiB）；FastVLM/Gemma 4 的 `.litertlm` 文件从模型发布页下载后，在应用中单独导入（当前模型卡文件分别约 1.1 GB、2.58 GB）。不需要一次下载全部模型。

## 测试原则

- 每张测试图片可勾选多个模型，应用按顺序逐个加载、推理、释放，避免同时占用大量内存。
- 两个 YOLO 模型使用 Ultralytics 默认推理阈值：conf=0.25、IoU=0.50、max_det=300；原始 ONNX 输出在 Android 侧按官方默认单标签 NMS 规则解码。
- YOLOv8s-Worldv2 同时提供原始 `world_classes.json`（86 类）与扩展 `world_classes_expanded.json`（90 类）两个对照版本；原始 86 类及其顺序完全保留，扩展版只在末尾增加 4 个诊断提示词。两者来自同一官方检查点，推理阈值和后处理规则不变；每次报告记录词表和模型文件 SHA-256。
- 两个 VLM 使用同一条固定中文视觉描述指令，不接入 OCR，不做文字二次确认或视觉/OCR 仲裁。
- 应用记录原始模型输出、初始化/推理耗时、模型文件大小和 SHA-256、原始检查点 SHA-256、导出配置、类别词表 SHA-256、设备信息、图片 SHA-256、人工参考答案。
- TXT 报告只记录实验事实，不自动把模型置信度解释成真实概率。准确率/召回率由后续根据人工参考答案和原始输出综合评估。

## 设备说明

目标设备为 vivo X200 Pro（V2405A），vivo 官方规格为 MediaTek Dimensity 9400。FastVLM/Gemma 4 使用通用 LiteRT-LM CPU/GPU 权重；不要导入 Qualcomm SM8750/SM8850 专用 NPU 文件。

## 模型来源与许可提示

- YOLOE / YOLOv8s-Worldv2：Ultralytics 权重和代码按其对应许可证分发；本实验包仅用于模型评估。若后续进入产品集成，先单独审查 AGPL-3.0/商业授权要求。
- FastVLM-0.5B：LiteRT Community 转换版，沿用 Apple Machine Learning Research Model License Agreement；导入前请阅读模型页许可证。
- Gemma 4 E2B-it：LiteRT Community `.litertlm` 发布版；同时遵守其发布页及底层 Gemma 模型条款。

## 操作

1. 安装 APK。
2. 打开本项目 [Vision Arena 工作流](https://github.com/vobichngan285-collab/kanzi-assistant/actions/workflows/bluestar-vision-arena-v001.yml?query=branch%3Aexp%2Fbluestar-vision-arena-v001-20261203)，从同一次构建产物下载 APK、YOLOE ONNX、YOLOv8s-Worldv2 原始 86 类 ONNX 和扩展 90 类 ONNX，再分别导入。不要跨不同构建批次混用 APK、ONNX 和 MODEL_PROVENANCE 文件，否则模型 SHA-256 与导出来源可能不一致。
3. 如需测试 VLM，再从 FastVLM/Gemma 4 模型页下载通用 `.litertlm` 权重并导入。
4. 选择图片或拍照，填写场景编号和人工参考答案。
5. 勾选要参赛的模型，点击“运行所选模型”。
6. 测试完成后导出 TXT，将 TXT 和对应原图一起上传，便于核对。

本项目不修改蓝星正式版、蓝星离线版、OpenOCR v0.1.11 冻结资产及既有 YOLOE v0.0.6 实验分支。


## 报告完整性

TXT 中包含图片 SHA-256、每个模型权重 SHA-256、词表 SHA-256、模型配置、统一 VLM 提示词、初始化/预处理/推理/后处理耗时及原始输出。每个模型单独初始化和释放；不同时常驻内存。
