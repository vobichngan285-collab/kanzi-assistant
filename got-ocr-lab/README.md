# 蓝星 GOT-OCR 实验室 0.1.0（CPU baseline）
独立包名 com.vobich.bluestar.gotlab。仅 OCR、流式离线 TTS 和真实计时；不改原有实验或正式版。
上游 MosRat/got.cpp 91a955c0ab828e9fb9410a5c7dd31b1a0e5bf174，保留其 GOT 普通 OCR prompt、256×1024 embedding 及 sampler；1024×1024 RGB bicubic、CLIP mean/std。ORT Android CPU encoder + pinned upstream llama.cpp CPU decoder, Q4_K_M. Model files SHA256 checked on import/download. Separate model files not packaged in APK.
先下载/导入模型，选线程，预加载，选原图，开始识别。首次朗读从点击识别请求开始，不含拍照和预加载，TTS callback 非真实出声。日志记录各阶段和实际 CPU backend；模型量化和 Android resize parity 尚需实机验证。取消会销毁 native decoder process, ORT encoder 当前执行完成后退出，不假报成功。GPU encoder/decoder 未实现，不能选择或宣称已验证；先建立 CPU baseline.
