# 蓝星 YOLOE-26n + OpenOCR 智能仲裁实验 v0.0.4

本实验从已发布的 v0.0.3 多类别候选实验分支派生，使用独立 applicationId：`com.vobich.bluestar.yoloelab.v004`。不修改蓝星正式版、离线版、冻结 OpenOCR baseline、v0.0.2 或 v0.0.3。

## 本版目标

把已讨论确认的识别链路落到独立实验包：

1. 官方 YOLOE-26n prompt-free 模型输出原始 one-to-many 类别分数。
2. Android 端保留所有达到低阈值的候选，执行同类别 NMS。
3. 将同一物体的跨类别假设分组；每个物体最多显示 Top 5 个不同类别。
4. 低排名类别保留为不播报的内部 OCR 备用池，避免正确类别刚好排第 6 时被硬删除。
5. 复用蓝星冻结 OpenOCR v0.1.11 的文字检测、文字识别模型和字典，对整张图只执行一次 DB 检测，再批量识别文字框。
6. 将 OCR 文字框按坐标归属到物体 ROI，与视觉候选进行本地规则仲裁。
7. 证据不足或相互冲突时明确报告不确定，不强行选择最高分类别。
8. 使用 Android 系统中文 TTS 播报最终判断。

## YOLOE 模型

- 官方 checkpoint：`yoloe-26n-seg-pf.pt`
- 官方来源：`https://github.com/ultralytics/assets/releases/download/v8.4.0/yoloe-26n-seg-pf.pt`
- 官方类别词表：4,585 类
- 导出：raw one-to-many ONNX，`nms=None`
- 不训练、不微调、不剪枝、不修改词表、不量化
- 低阈值 0.30；高阈值 0.60；同类别 NMS IoU 0.70
- 物体分组使用 seed-based IoU >= 0.50，避免简单连通分量造成 A-B-C 传递链误合并
- 大面积、贴边的场景候选独立保留，不作为具体物体 ROI 进行 OCR 或播报
- 每个物体的主候选最多 5 个不同类别；其余通过阈值且经 NMS 保留的类别仅作为内部 OCR 备用候选，不直接播报
- 置信度分数不是校准后的真实概率

## OpenOCR 资产与执行方式

模型资产来自蓝星已冻结 OpenOCR v0.1.11，构建时从已验证的 OpenOCR v0.3.0 发布 APK 提取，并通过原始资产 SHA256 清单逐项校验：

- `repvit-db.onnx`：DB 文字检测
- `rep.onnx`：RepSVTR 文字识别
- `chars.txt`：原始中文字符字典

Android 端复用冻结基线的 DB 检测器、官方几何处理、透视裁剪和 CTC greedy 解码逻辑。只引入 ONNX Runtime CPU 和 OpenCV；本版不移植 MNN/OpenCL 协同路径，也不修改 OpenOCR 原模型权重或字典。

每张图片只做一次整图 DB 文字检测（长边 1600），然后对检测到的文字框进行一次批量识别。OCR 结果根据文字框中心和物体 ROI 的空间关系归属到具体物体，不为每个类别候选重复运行 OCR。

## 仲裁规则（首轮实验规则）

- OCR 文字与某个视觉类别的精确名称或已配置别名唯一匹配，且识别分数达到实验门槛 0.50：标记 `OCR_CONFIRMED`。
- OCR 唯一匹配到主 Top 5 以外、但仍在内部备用池中的类别：允许 OCR 将该类别提升为最终候选，并记录 `promoted_from_ocr_reserve=true`。
- 多个类别同时匹配：`OCR_AMBIGUOUS`。
- 读到文字但没有类别匹配：`OCR_UNMATCHED`。
- 读到文字但识别分数不足：`OCR_WEAK`。
- 没有可用文字：`NO_TEXT`，只报告视觉候选，不把最高分说成确定事实。

目前内置的品牌/类别别名仅用于首轮实验（例如 Coca-Cola / Coke、Tabasco、ruler、cup、laptop 等），不是通用语义理解系统。需要通过真机样本逐步扩充和验证。

## 真机测试

1. 安装 v0.0.4，不用卸载 v0.0.3。
2. 使用之前相同的可乐瓶参照图，确保照片方向和分辨率一致。
3. 查看每个物体的 Top 5、OCR 文字、最终仲裁状态，以及是否通过 OCR 备用池找回 Coke。
4. 点击“复制完整候选 JSON（含坐标）”，把完整 JSON 发回分析。
5. 再测试尺子、电脑等有文字和无文字物体，以及多个物体同时出现的照片。
6. 记录 YOLOE 推理、YOLOE 后处理、DB 检测、OCR 识别、总耗时和手机内存情况。

## 尚待真机验收

- 物体分组和大区域场景过滤阈值仍是实验启发式，可能需要用更多图片校准。
- OCR 文字框归属依赖检测框位置；弯曲瓶身、反光、小字号或遮挡文字可能无法识别。
- 0.50 OCR 字符分数门槛和别名表尚未用真机真值集校准。
- 本版使用 OpenOCR CPU ORT 路径，不代表已经实现 GPU 加速。
- TTS 使用系统本地中文语音，是否有可用中文语音取决于手机系统设置。
- GitHub 构建通过不等于 vivo X200 Pro 真机验收；性能、内存和识别准确率以实际测试为准。

APK 不申请 INTERNET 权限。