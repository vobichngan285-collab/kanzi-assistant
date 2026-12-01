# BlueStar Qwen Bridge v0.1.13：纯原生冷启动读屏对照（未通过真机验收）

## 本次唯一实验变量
从 v0.1.12 `d584f62429358b7a414a638a01fe8a971a2f4f23` 建立独立实验分支。把**唯一**系统桌面 LAUNCHER 转到既有的 `ReaderCheckActivity`，因此点击桌面图标首先打开纯原生页面；`LabActivity` 仍是 `ACTION_SEND text/plain` 分享接收器，但不再是桌面 LAUNCHER。

纯原生页面的 `onCreate`、`onResume`、`onWindowFocusChanged` 仅被动记录 `A11Y_COLD`；不会创建 WebView、TTS，也不会预启动千问主界面。点击「打开蓝星千问主界面」才进入原有的蓝星 Activity；随后**按系统返回键**回到同一原生读屏页，记录 `visited_lab=true` 的状态变化。本版不增加第二个桌面图标，不请求无障碍焦点，不加入新的系统服务或权限。

原 `LabActivity` 只是移除上一轮临时的「读屏对照（实验）」按钮，恢复七个简洁按钮，并修改版本显示为 0.1.13。**v0.1.9 的千问图片分享、公开链接正文提取、WebView 和自动 TTS 代码保持不变。**

## vivo V2405A 真机验收顺序
1. 安装同包名、相同固定证书的 v0.1.13，不卸载、不清除数据。如桌面仍是上一个任务画面，可在系统「应用信息」中**强行停止**蓝星（不会清除数据），再从桌面图标启动，以确保第一屏确实是原生对照页。
2. **不要先点「打开蓝星千问主界面」**。先测试冷启动页面标题和「读屏测试按钮」是否能由手机已有的系统读屏朗读。
3. 再点击「打开蓝星千问主界面」，测试主页是否能读屏。按系统返回键回到原生页，确认这时是否仍能读屏。
4. 在原生页点击「分享本页及主程序诊断日志」，可导出包含 `A11Y_COLD stage=CREATE_NATIVE_ONLY/OPEN_LAB/RESUME/WINDOW_FOCUS_TRUE` 的日志。不要仅依据 touch_exploration=false 判定原因。
5. 若冷启动原生页也失败，本次即形成了排除主界面预初始化影响的反证；停止后续 OCR 实验。无论结果如何，构建通过不等于真机读屏通过。

## 保护项
不修改正式 BlueStar Guide v1.0.98，不触碰 OpenOCR `baseline/openocr-meanfix-v0111-20261128`，不改历史 v0.1.6/v0.1.7 稳定对照与既有 Qwen Bridge 实验分支。读屏失败不得升级稳定基线。
