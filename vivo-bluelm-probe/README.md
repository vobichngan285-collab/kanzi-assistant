# 蓝星 vivo JoviKit 连接探测 v0.0.2
2026-12-01，基于真机成功 v0.0.1 (25c0c2214df0c0a14eacec05e08946a2263a6ebc)，复用 UI、系统保存日志、设备/权限元数据及已验证 Gradle/固定签名发布流程。新独立分支，不改 main、正式蓝星、OpenOCR、千问及 v0.0.1 Release。

真机 v0.0.1 日志 117–135 行：AIService 2.3.65.52；两个 JoviKit CV/NLP 服务启用且未声明绑定权限；LLMService/LVMService 受签名权限限制。不上传用户原始日志。官方 https://developers.vivo.com/product/ai/jovikit 确认端侧能力开放框架，但未获得视觉大模型 SDK 或接口协议。官方 https://developers.vivo.com/doc/d/94079ff7fd20038c3123b3389a1d9dfe 指明 VSM 可获取 SDK；JoviKit 支持 jovisp@vivo.com（官方联系页 https://developers.vivo.com/doc/d/a74d0ce7896bd3a9a143691aecfe2fa9）。

范围：仅 com.vivo.aiservice 的两个已知 JovikitCvService / JovikitNlpService。移除 QUERY_ALL_PACKAGES，使用单包 queries；无任何请求权限，无相册、摄像头、无障碍、联网。仅用户点击后，校验厂商系统包、组件 enabled/exported、无声明权限，再用 Android 标准显式 bindService，记录返回值、连接/拒绝/空绑定/死亡、标准 IBinder.getInterfaceDescriptor（后台线程）、用时；每个最多6秒等待，解绑后才进入下一项，离开界面取消。不向受保护服务绑定；不进行任何私有业务事务、不传图片、不猜测参数、不提取模型。系统服务自身行为不能由探测程序保证，建议测试时关闭 Wi-Fi 与移动数据。

测试：覆盖 v0.0.1，打开飞行模式并确认 Wi-Fi 关闭，点击开始 JoviKit 连接测试，等待两个服务完成，导出日志。连接成功只证明绑定成功，不证明视觉大模型可调用、模型已下载或离线多轮推理。若缺少官方 SDK，先获取 SDK/授权后才编写实际问答实验。
