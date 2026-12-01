from pathlib import Path
import xml.etree.ElementTree as ET
b=Path("qwen-a11y-probe")
manifest=(b/"app/src/main/AndroidManifest.xml").read_text()
service=(b/"app/src/main/res/xml/probe_accessibility.xml").read_text()
java=(b/"app/src/main/java/com/vobich/bluestar/qwenprobe/ReadOnlyProbeService.java").read_text()
gradle=(b/"app/build.gradle").read_text()
m=ET.fromstring(manifest)
s=ET.fromstring(service)
ns="{http://schemas.android.com/apk/res/android}"
launchers=[]
for activity in m.findall(".//activity"):
    for f in activity.findall("intent-filter"):
        actions={a.get(ns+"name") for a in f.findall("action")}
        categories={a.get(ns+"name") for a in f.findall("category")}
        if "android.intent.action.MAIN" in actions and "android.intent.category.LAUNCHER" in categories:
            launchers.append(activity.get(ns+"name"))
assert launchers==[".MainActivity"],launchers
services=m.findall(".//service")
assert len(services)==1 and services[0].get(ns+"name")==".ReadOnlyProbeService"
assert services[0].get(ns+"permission")=="android.permission.BIND_ACCESSIBILITY_SERVICE"
assert not m.findall(".//uses-permission"),"Must not ask for app-level privileges"
assert s.get(ns+"packageNames")=="com.aliyun.tongyi"
assert s.get(ns+"accessibilityFeedbackType")=="feedbackGeneric"
assert s.get(ns+"canRetrieveWindowContent")=="true"
assert not any(key in service for key in [
    "flagRequestTouchExplorationMode","flagRequestFilterKeyEvents","flagRetrieveInteractiveWindows",
    "canPerformGestures=\"true\"","canRequestTouchExplorationMode=\"true\""])
assert not any(key in java for key in [
    "dispatchGesture(", "performGlobalAction(", "onKeyEvent(",
    "requestTouchExploration", "takeScreenshot(", "getClipboard"])
assert java.count(".performAction(")==1
assert "AccessibilityNodeInfo.ACTION_CLICK" in java
assert 'click_pending' in java and 'CLICK_TTL_MS = 20000L' in java
assert 'photoCount != 1' in java and 'editCount != 1' in java
assert 'inSameComposer(c)' in java and 'hasGeometry' in java
assert 'sendPath.equals(parent + ".1.1.1")' in java
assert 'editPath.equals(parent + ".1.0.0")' in java
assert 'SEND_PATH' not in java
assert 'ABORTED_INVALID_GEOMETRY' not in java
assert 'sendBounds.width() > 20' in java
assert 'getDisplayMetrics().widthPixels' not in java
assert "click_pending\", false" in java
assert "NO_CHAT_TEXT_SAVED_OR_EXPORTED" in java
assert 'getRootInActiveWindow()' in java
assert 'armed' in java
assert "com.vobich.bluestar.qwenprobe" in gradle
assert "versionName '0.1.4'" in gradle
assert 'com.vobich.bluestar.freshreader' not in gradle+manifest
print("CONTROLLED_SEND_GUARD=PASS; A11Y and Qwen nodes require vivo on-device testing")
