# 蓝星千问 v0.1.7 前台先行快捷拍照专项

基于独立 v0.1.6（1fb19b44533ba9c8116b75e905fe8a254e305588）。v0.1.6 真机两次照片/提示图成功，但 HANDOFF_ACTIVITY_REQUEST 后均无 Activity 创建/焦点，8秒超时；第三次前台安全检查取消。不能认定系统拦截的具体机制。

依照自有仓库优先原则，核对正式版 v1.0.98 HomeActivity、QuickPhotoActivity、C110ListenService、C110QuickShotController；正式版有成熟前台入口和拍照任务调度，但未找到已验证的后台跨应用传图。复用本实验 LabActivity（原相册分享的实际 Activity）和既有 Camera2、QuickPromptImage、Activity ACTION_SEND/读权限、单次语义发送验证及增量 TTS。只修改快捷链路顺序：千问前台确认 -> 用户悬浮按钮触发时请求现有 LabActivity -> 取得焦点、一次性令牌 -> 原无预览拍摄 -> 合成指令图 -> 同一有焦点 Activity 传图。原相册方法、Camera2、观察与TTS保持原样，CI对照冻结代码。可能短暂看到蓝星原界面，无预览/无需确认。若 Activity 未启动/未获焦点，不拍摄、不自动重试；焦点丢失则取消。旧过渡窗口不再调用。保留现有诊断，记录 LAB_FOREGROUND_REQUEST_BEFORE_CAPTURE、LAB_FOREGROUND_FOCUSED_CAPTURE_BEGIN 等。

测试：覆盖安装、启用蓝星无障碍和快捷拍照，进入千问无待发图片界面，点悬浮拍照一次，不手动发送，观察是否先回蓝星再自动到千问识别及朗读。失败导出诊断。真机是否允许 Activity 启动仍需验证。未新增任务、C110或灰度省流；正式版和历史实验包均不改。
