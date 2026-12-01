# 蓝星 vivo JoviKit 请求结构探测 v0.0.4
基于真机成功的 v0.0.3 (29e7d6d5465114fe54a8bbf5d27f03eb47375ddc)，复用原 DEX 声明解析、安装路径、UI/导出、构建和签名。v003 日志发现两个真实 request 接口：CV getServiceInfo()/visionDetectSyn(VisionInfo,String)/visionDetectAsync(VisionInfo,String,ICVResponse)，NLP getServiceInfo()/parseTextSyn(NlpInfo)/parseTextAsync(NlpInfo,INLPResponse)。未证明能力、字符串语义或授权。原日志不上传。
此次仅新增 VisionInfo、NlpInfo、ICVResponse、INLPResponse 四个已知声明目标，记录公开方法签名、继承接口、数据类非合成实例字段及公开静态字段名称/类型/访问标记。静态字段不读取值，业务代码体不读取，不提取私有业务逻辑、模型或用户数据，不加载/执行第三方代码、不绑定、不发送请求、不绕过权限。不导出原始APK。限额沿用 v003。纯 Java 畸形输入及数据类/接口声明回归测试。
getServiceInfo() 已确认方法签名但没有可靠的合法调用契约/SDK；本版不会尝试调用，不会伪造能力列表。根据实测结构判断视觉服务能否接受图片、指令及结果类型，之后仅在确认受支持的正常接口时开展真实模型能力实验。
测试：覆盖安装，点击开始请求结构探测，导出日志。正式蓝星、千问实验、离线OCR与历史成功版本保持原样。自主研究优先，不申请、不联系官方。
