# 蓝星 vivo 视觉实验 v0.0.1
独立包 com.vobich.bluestar.vivovisionprobe，沿用 v008 工程构建与固定证书，不覆盖旧探测包、正式版或 OpenOCR。仅在拥有原厂 SDK 使用权时运行本地测试；不包含或发布任何 vivo APK、模型、原生库。
1. 安装后点击“检查本机视觉资源”，同时检查 com.vivo.visionaid 与 com.vivo.visionaid.builtin 的公开 APK 条目和已声明服务权限。
2. 点击“本地 OCR 实测”，阅读使用许可提示，选择本次提供并分析的 5.3.2.1 原版 base.apk。APK SHA-256 必须完全匹配。仅临时复制到本应用私有缓存、提取固定 3 个 SO 与 2 个模型。使用原厂公开 Java wrapper，不修改原包，不跳过任何原厂检查。仅生成固定合成文字 Bitmap。CPU 初始化参数来自该 APK 的实际调用点，返回 0 才执行识别，其他状态停止。原生调用运行在本应用独立 :ocr 进程，仍以本应用 UID 运行；没有 INTERNET 权限，不调用 OEM 服务，120 秒后终止自己的 OCR 进程。可能发生 native crash；已写入的阶段日志可在主界面查看。应用不需要 Root、真实照片、无障碍权限或其他应用界面。
3. 返回主界面，导出 TXT。查看 INIT_RETURN、OCR_JSON、OCR_ELAPSED_MS；JSON 非空不等于文字识别正确。
图片描述配置和模型在上传 APK 中未找到，不执行图片描述。安装版资源清单不代表下载模型可用，不访问原厂私有目录。尚无实机成功证明；签名权限保护的 ExpressAbilityService 不调用。
