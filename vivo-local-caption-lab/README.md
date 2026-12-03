# BlueStar Vivo Local Caption Probe 0.0.1

独立实验包，只研究 vivo 看见 APK 内的本地 ImageCaptionSDK 与本地视觉模型包。不会调用云端视觉问答，不修改 BlueStar 正式版、离线版或现有 OCR 基线。

## 本版目的

1. 由用户通过系统文件选择器导入自己提供的 vivo 看见原始 APK。
2. 在本实验应用私有目录中提取 APK 的 arm64 原生库，并通过 Android DexClassLoader 加载原始 APK 内的 SDK 类。
3. 调用 ImageCaptionSDK 的平台检测、创建/释放接口，确认本机是否支持该本地运行时。
4. 复用原 APK 内置的模型下载 SDK，查询并下载 visionaid_env 本地模型包。
5. 下载完成后扫描模型包内容，为下一版生成正确的 MTK 配置并执行离线图像描述做准备。

## 隐私与数据边界

- 本版不读取 IMEI、序列号、GAID 或其他设备标识；传给模型下载 SDK 的标识接口使用空值和受限标记。
- 只在用户选择原始 APK 后读取该 APK。
- APK、下载模型和日志都保存在本实验应用私有目录；不会上传到 GitHub。
- 模型包下载需要网络，但图像推理目标是本地运行；本版不上传测试图片，不调用云端图像理解服务。
- Android 14 及以上动态加载要求：原始 APK 复制到应用私有目录后会设置为只读，再交给 DexClassLoader。

## 设备

目标设备为 vivo X200 Pro。vivo 官方规格标注处理器为 MediaTek Dimensity 9400，因此本地模型配置应优先验证 MTK 分支，而不是 Snapdragon 分支：
https://www.vivo.com/en/products/param/x200-pro

## 操作

1. 安装 APK。
2. 点击“导入 vivo 看见原始 APK”，选择此前上传的 base.apk。
3. 点击“检查本机 ImageCaption 原生 SDK”，记录平台枚举值和原生接口返回值。
4. 点击“获取本地视觉模型包”，等待模型 SDK 查询和下载回调。
5. 点击“扫描本地模型文件”，确认 vivoModels.zip、configmtk.json、res101.pth.tflite.dla、gpt2.pth.tflite.dla、vocab.txt 等文件是否出现。
6. 导出 TXT 日志并上传，以便完成下一阶段的本地推理适配。

## 重要说明

0.0.1 是“本地 SDK 与模型包获取”验证版，还不是最终图像描述运行版。只有取得真实模型包并核对其文件结构、配置和平台适配后，才会加入实际图片推理，避免凭文件名猜测模型配置或编造识别结果。
