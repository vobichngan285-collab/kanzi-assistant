from pathlib import Path
import xml.etree.ElementTree as ET
base=Path("qwen-rebuild")
j=(base/"app/src/main/java/com/vobich/bluestar/freshreader/MainActivity.java").read_text()
m=(base/"app/src/main/AndroidManifest.xml").read_text()
g=(base/"app/build.gradle").read_text()
android="{http://schemas.android.com/apk/res/android}"
tree=ET.fromstring(m)
launchers=[]
for activity in tree.findall(".//activity"):
    for item in activity.findall("intent-filter"):
        actions={a.get(android+"name") for a in item.findall("action")}
        cats={a.get(android+"name") for a in item.findall("category")}
        if "android.intent.action.MAIN" in actions and "android.intent.category.LAUNCHER" in cats:
            launchers.append(activity.get(android+"name"))
assert launchers==[".MainActivity"],launchers
assert m.count("android.intent.category.LAUNCHER")==1
assert "com.vobich.bluestar.freshreader" in g
assert "com.vobich.bluestar.qwenbridge" not in g+m+j
assert "BIND_ACCESSIBILITY_SERVICE" not in m
assert "TTS_LAZY_CREATE" in j and "new WebView(this)" in j
assert "qianwen" in j and "answer-common-card" in j
assert "ACTION_SEND" in j and "ACTION_IMAGE_CAPTURE" in j
print("Clean native rewrite guard passed; physical screen-reader validation required")
