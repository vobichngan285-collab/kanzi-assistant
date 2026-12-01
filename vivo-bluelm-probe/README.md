# 蓝星 vivo BlueLM 接口探测 v0.0.1
2026-12-01。目标：X200 Pro（天玑9400、Android16）上直接使用 vivo 端侧视觉大模型：任意图片+提示词、多轮会话、流式回复、完全离线；不依赖千问 App、小窗、无障碍操作。不承诺已接入模型。

官方调查：
- https://developers.vivo.com/product/ai/jovikit ：端侧 AI 应用级、原子级、部署级能力。
- https://developers.vivo.com/product/ability/20 ：多模态视觉问答、vivo 看见多轮对话。
- https://www.vivo.com.cn/brand/news/detail?id=1389&type=0 ：BlueLM-Nano 端侧感知、记忆，复杂任务云端；2026-09-16。
- https://aitools.vivo.com.cn/docs ：第三方能力接入智能体不等于第三方直接调用模型。
- https://developers.vivo.com/doc/d/a74d0ce7896bd3a9a143691aecfe2fa9 ：官方咨询 jovisp@vivo.com / developers-ai@vivo.com。
- 未获得可实际调用的端侧图文问答 SDK、模型权重或 X200 Pro 兼容表。禁止假造接口或私有 Binder 调用，禁止绕过签名权限。

独立包 com.vobich.bluestar.vivoprobe，继承 v0.1.8 已验证 Gradle/签名/CI 配置 (4179441aaa620a778d07682752429a91d489f34c)，基于 main 8d67d67dea6a3639d85d5a1e1638c57802dfe8db 独立分支，未改正式版、千问版、OpenOCR 或 Windows。扫描通过 Android 公共 PackageManager 读取 OEM 系统组件声明；使用 QUERY_ALL_PACKAGES 仅因未知厂商包名，程序仅筛选 vivo/bbk/iqoo 等厂商系统包和 AI 关键词，未匹配 App 不导出。无 INTERNET、摄像头、无障碍、存储权限。仅记录型号、Android 版本、匹配包版本、导出的 Activity/Service/Provider 名称和声明权限/本程序权限状态；不访问组件、不执行 Binder、不读取 App 数据或聊天、不上传。通过系统保存文件选择器导出本地日志，需用户主动操作。内部测试包不作应用商店分发；包可见性和关键词筛选均有局限。权限/导出标志仅为线索，不代表存在可用模型接口。

测试：安装独立 APK，点击开始本机探测，再导出诊断日志。可在飞行模式进行，但此次只验证元数据扫描，不代表离线推理。随后根据真实日志及官方 SDK 文档判断合规接入路径。后续模型验收：同一彩色图片三轮不同问答、完全断网、首字/生成速度、正确性、内存与功耗，不修改正式版；官方没有授权入口时停在调查阶段。
