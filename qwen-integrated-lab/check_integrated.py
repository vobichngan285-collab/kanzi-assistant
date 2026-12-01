from pathlib import Path
import xml.etree.ElementTree as ET
b=Path("qwen-integrated-lab")
j=(b/"app/src/main/java/com/vobich/bluestar/qwenintegrated/LabActivity.java").read_text()
s=(b/"app/src/main/java/com/vobich/bluestar/qwenintegrated/QwenAutoSendService.java").read_text()
m=(b/"app/src/main/AndroidManifest.xml").read_text()
x=(b/"app/src/main/res/xml/probe_accessibility.xml").read_text()
g=(b/"app/build.gradle").read_text()
assert "versionName '0.1.2'" in g and "versionCode 3" in g
assert "com.vobich.bluestar.qwenintegrated" in g
assert m.count("android.intent.category.LAUNCHER")==1
assert "QwenAutoSendService" in m and "BIND_ACCESSIBILITY_SERVICE" in m
assert "com.aliyun.tongyi" in x and 'canRetrieveWindowContent="true"' in x
assert "flagRequestTouchExplorationMode" not in x
assert "authorizeCapturedPhotoSend()" in j and "PROMPT_IMAGE_LAUNCHED auto_send_armed=true" in j
assert "AUTO_SEND_SERVICE_NOT_ENABLED" in j
assert "CLICK_TTL_MS = 20000L" in s and "inSameComposer(c)" in s
assert s.count(".performAction(")==1
assert not any(t in s for t in ["dispatchGesture(","performGlobalAction(","onKeyEvent(","takeScreenshot(","getClipboard"])
assert "NO_CHAT_TEXT_SAVED_OR_EXPORTED" in s
for t in ['ScrollView scroll=new ScrollView(this);','shareWeb=new WebView(this);','logOwnAccessibility(', 'logView=label(root,"");logView.setTextIsSelectable(true);']:assert t in j,t
ET.fromstring(m);ET.fromstring(x)
print("INTEGRATED_CAPTURE_SEND_STATIC_GUARD=PASS")

obs=(b/"app/src/main/java/com/vobich/bluestar/qwenintegrated/QwenAnswerObserver.java").read_text()
assert 'QwenAnswerObserver.sample' in s and 'answerHandler.postDelayed(answerPoll,350L)' in s
assert 'answer_trace' in obs and 'answer_candidate' in obs
assert 'NO_ANSWER_TEXT_IN_EXPORTED_LOG' in j
print("ANSWER_INCREMENTAL_OBSERVER_STATIC_GUARD=PASS")

sp=(b/"app/src/main/java/com/vobich/bluestar/qwenintegrated/QwenStreamingSpeaker.java").read_text()
assert 'committedText' in sp and 'candidate.startsWith(committedText)' in sp
assert 'TextToSpeech.QUEUE_ADD' in sp and 'FINAL_TAIL_IDLE_MS=3000L' in sp
assert 'PAUSED_CONTENT_REWRITE_NO_REPLAY' in sp
assert 'stream_muted' in j and 'stream_muted' in sp
assert 'streamingSpeaker.tick(' in s and 'streamingSpeaker.close()' in s
assert 'stream_first_start_ms' in j
print("STREAMING_TTS_DEDUP_STATIC_GUARD=PASS")
