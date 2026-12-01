# vivo JoviKit 端侧视觉问答研究（2026-12-01）
## 冻结基线
v0.0.2 commit 0883984c178c1e777648dbf3f3ccb617b6ce7aba，CI 46679683907 success，release bluestar-vivo-bluelm-probe-v002-20261201。真实 X200 Pro V2405A Android16 日志显示 AIService 2.3.65.52，CV bind true / 198ms connected / 212ms descriptor / unbound，NLP bind true / 8ms connected / 19ms descriptor / unbound。接口分别为 com.vivo.aiservice.jovikit.cv.ICVRequest 与 com.vivo.aiservice.jovikit.nlp.INLPRequest。均未声明绑定权限。连接成功不代表业务调用授权、模型存在或离线推理；没有网络状态记录，不把它当离线推理证据。原始用户日志不上传。既有 release、分支不修改。
## 公共资料调查
- https://developers.vivo.com/product/ai/jovikit 确认系统级端侧 AI 开放能力分应用、原子、部署三级；未提供可核验的 CV/NLP AIDL 方法或视觉多轮调用示例。
- https://developers.vivo.com/product/ability/20 确认多模态视觉理解及 vivo 看见多轮对话，不能推断 JoviKit 两个接口包含同一模型。
- https://developers.vivo.com/doc/d/94079ff7fd20038c3123b3389a1d9dfe 官方 VSM 获取路径：Android Studio 插件市场；实际 SDK 文件及兼容列表尚未取得。
- 检索两个精确 descriptor 及 JoviKit Android SDK/AAR/Maven/公开案例，没有得到可信的调用协议。云端 SDK 和智能体工具接入协议不能冒充端侧模型接口。
## 下一步（自主研究优先，暂不注册或联系官方）
取得可合法使用的 SDK 或公开接口定义，核查能力列表、方法签名、版本兼容、请求与回调、图像输入、文本提示词、会话 ID、权限要求、流式增量、取消与释放。在本人设备上仅作正常授权范围内的接口分析，不绕过签名、白名单或鉴权，不猜测 Binder transaction code。优先 VSM 插件或公开示例；如未获取，不发布重复连接或假推理 APK。实际 SDK 可由用户从开发工具导出 AAR/JAR、示例或文档提供，无需提供密钥。官方合作申请为用户明确批准后的备选。
## v0.0.3 准入/验收
先确认真实视觉大模型能力并找到正常调用契约；否则只记录阻塞，不承诺制作可推理包。使用已验证 v0.0.2 UI、包名、签名和构建流程；独立实验分支。默认使用自制彩色测试图（红蓝物品、方向、文本）与三轮不同提示，第一轮描述、第二轮相对位置、第三轮追问前一回答；验证断网（飞行模式、Wi-Fi/移动数据关闭）、首字时间、总耗时、文字正确性、上下文保留、是否流式及进程内存、错误与取消。无障碍/客户端跳转不是目标。没有真实结果前不改正式蓝星/C110/OpenOCR/Windows。
