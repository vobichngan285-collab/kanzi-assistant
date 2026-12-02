# 蓝星 YOLOE-26n 官方原版手机实验 v0.0.2

本项目是独立 Android APK，不修改蓝星正式版，也不修改已经完成的蓝星离线版。v0.0.2 使用独立应用包名，可与 v0.0.1 并排安装，方便对同一张照片进行前后对照。

## 模型来源

- 官方 checkpoint：`yoloe-26n-seg-pf.pt`
- 官方地址：`https://github.com/ultralytics/assets/releases/download/v8.4.0/yoloe-26n-seg-pf.pt`
- 推理模式：Prompt-free
- 类别：官方内置 4,585 类
- 不需要用户输入文字提示或视觉示例
- 不训练、不微调、不裁剪、不量化、不改类别词表

## 为什么 APK 内不是 .pt

PyTorch `.pt` 是官方原始 checkpoint，不是 Android 应用可直接调用的推理格式。构建时使用 Ultralytics 官方 exporter 将其转换为 ONNX；这只改变序列化/运行格式，不重新训练或改变模型权重。

为让 Android 输出与官方默认 YOLOE-26 prompt-free 推理路径一致，导出图固定使用官方默认的一对多检测头和类别相关 NMS：640 输入、conf=0.25、iou=0.7、agnostic_nms=false、max_det=300。v0.0.1 曾误设为 agnostic_nms=true；v0.0.2 已纠正为官方默认值。导出后 APK 使用 ONNX Runtime Android 在手机本地运行。模型文件、原 checkpoint SHA-256、ONNX SHA-256 和完整导出报告会随构建产物提供。

## 手机上怎么测

1. 安装 APK 并授予相机权限。
2. 启动后置摄像头。
3. 对准街道物体、公共设施、卫生间/男女标识、出口、电梯、菜品等。
4. 点击“拍照识别”。
5. 查看原图标注框、类别名称、置信度和本机推理耗时。
6. 也可以从相册导入图片做对照。

本版重点验证官方默认 NMS 设置对类别误判、重叠检测框的影响；同时在导出报告中保留 PyTorch .pt 与 ONNX 的同图检测结果对照。不加入 OCR、千问、自动导航或原有蓝星离线版代码。首轮以真机能否正确加载、推理和输出为验收目标；速度与识别效果必须在 vivo X200 Pro 实测，不能用云端结果代替。

## 官方文档

- YOLOE：`https://docs.ultralytics.com/models/yoloe`
- ONNX 导出：`https://docs.ultralytics.com/integrations/onnx`
- 导出参数：`https://docs.ultralytics.com/modes/export`
