# JoviKit SDK 获取研究 v0.0.7（2026-12-02）
基线：v006 5838f927153fcbd1d0d3b4f2a732b9de0230f022，构建 46685969503 成功。真机两服务绑定成功，公开 Stub 类可加载，但两者只有 asBinder / onTransact 公开声明，没有匹配的公开工厂；能力查询未执行。此前 v004 已确认 Bitmap、String、Parcelable、同步异步请求与回调声明。这些不证明视觉问答、实际调用授权、离线推理。原始日志不上传。
## 本轮公开资料复核
- https://developers.vivo.com/product/ai/jovikit 官方说明应用、原子、部署三级端 AI，列举大模型和视觉多模态。未得到具体已验证接口对应 SDK。
- https://developers.vivo.com/doc/d/94079ff7fd20038c3123b3389a1d9dfe （2025-07-10）说明 Android Studio 插件市场 vivo SDK Manager（VSM）获取能力资源。
- https://developers.vivo.com/ 官网页面列出 VSM，网页正文需要 JavaScript；公开搜索未找到可核验的 JetBrains 插件详情/下载件、JoviKit AAR/JAR、Maven 坐标或完整示例。Marketplace API 搜索尝试不可访问，不能推断插件已下架。
- https://developers.vivo.com/doc/d/a74d0ce7896bd3a9a143691aecfe2fa9 官方联系方式，JoviKit jovisp@vivo.com，VSM vsm@vivo.com；保留备选，不主动联系或申请。
- https://github.com/vivo-ai-lab/BlueLM 公开的 BlueLM-7B 是文本语言模型，不能替代视觉模型；https://openaccess.thecvf.com/content/CVPR2025/html/Lu_BlueLM-V-3B_Algorithm_and_System_Co-Design_for_Multimodal_Large_Language_Models_CVPR_2025_paper.html 证明研究团队曾在天玑9300部署多模态模型，但本轮没有找到可验证的 BlueLM-V-3B 公开权重/Android SDK，不能当成可用模型。
## 决策与准入
本轮不再编译重复探测包，不采用非公开代理构造或推测 Binder transaction，保持 v006 和全部历史分支、正式 BlueStar、Windows、OpenOCR 不变。
下一步可由用户在电脑 Android Studio Settings > Plugins > Marketplace 搜索 vivo SDK Manager，进入插件资源导航查 JoviKit/AI端能力/视觉多模态；如插件允许无需申请地下载 SDK，取得正式 AAR/JAR、版本说明及示例后再验证。只提供可合法使用 SDK 和文档，不需要账号密码、密钥或第三方 APK。若找不到插件或需要授权，则记录阻塞，再由用户决定是否走官方合作或另开公开权重多模态独立部署路线。不擅自切换。实际能力验收仍为图片+任意提示、三轮对话、断网、无需其他客户端前台、首字及总耗时、流式回调、错误和取消。没有成功推理证据，不给统计成功率。
