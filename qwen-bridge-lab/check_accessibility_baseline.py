from pathlib import Path
s = Path("qwen-bridge-lab/app/src/main/java/com/vobich/bluestar/qwenbridge/LabActivity.java").read_text(encoding="utf-8")
m = Path("qwen-bridge-lab/app/src/main/AndroidManifest.xml").read_text(encoding="utf-8")
checks = [
    "ScrollView scroll=new ScrollView(this);",
    "LinearLayout root=new LinearLayout(this);root.setOrientation(LinearLayout.VERTICAL);",
    "scroll.addView(root);setContentView(scroll);",
    "TextView t=new TextView(this);t.setTextSize(16);t.setText(s);root.addView(t);",
    "Button b=new Button(this);b.setAllCaps(false);b.setText(s);b.setOnClickListener",
    "shareWeb=new WebView(this);",
    "logOwnAccessibility(",
    "root.addView(shareLink);",
    "root.addView(target);",
    "root.addView(prompt);",
    "logView=label(root,\"\");logView.setTextIsSelectable(true);",
]
for check in checks:
    if check not in s:
        raise SystemExit("v0.1.6 accessibility baseline changed: " + check)
for banned in ("setScreenReaderFocusable(", "IMPORTANT_FOR_ACCESSIBILITY_NO_HIDE_DESCENDANTS", "setImportantForAccessibility("):
    if banned in s:
        raise SystemExit("Accessibility-sensitive override requires separate review: " + banned)
if ".ReaderCheckActivity" not in m or "Theme.Material.Light.NoActionBar" not in m or "BIND_ACCESSIBILITY_SERVICE" in m:
    raise SystemExit("Baseline app manifest changed")
if m.count('android.intent.category.LAUNCHER') != 1:
    raise SystemExit("Expected exactly one launcher entry")
print("Static accessibility baseline guard passed; physical screen-reader validation remains mandatory.")

import xml.etree.ElementTree as ET
root = ET.fromstring(m)
android = "{http://schemas.android.com/apk/res/android}"
activities = {a.get(android+"name"): a for a in root.iter("activity")}
reader = activities.get(".ReaderCheckActivity")
lab = activities.get(".LabActivity")
if reader is None or lab is None or reader.get(android+"exported") != "true":
    raise SystemExit("Cold-start reader must be an exported launcher Activity")
if lab.get(android+"exported") != "true":
    raise SystemExit("Qwen result share receiver must remain exported")
launchers = []
for name, activity in activities.items():
    for f in activity.findall("intent-filter"):
        actions = [a.get(android+"name") for a in f.findall("action")]
        categories = [a.get(android+"name") for a in f.findall("category")]
        if "android.intent.action.MAIN" in actions and "android.intent.category.LAUNCHER" in categories:
            launchers.append(name)
if launchers != [".ReaderCheckActivity"]:
    raise SystemExit("Only native reader Activity may be launched from desktop: "+str(launchers))
if not any(any(a.get(android+"name")=="android.intent.action.SEND" for a in f.findall("action")) for f in lab.findall("intent-filter")):
    raise SystemExit("Main Qwen share receiver must retain ACTION_SEND")
if "ACTION_SEND_MULTIPLE" not in s or "WEB_EXTRACTED" not in s or "void speak(String t)" not in s:
    raise SystemExit("Qwen bridge or TTS baseline was changed")

reader_source=Path("qwen-bridge-lab/app/src/main/java/com/vobich/bluestar/qwenbridge/ReaderCheckActivity.java").read_text(encoding="utf-8")
if "A11Y_COLD stage=" not in reader_source or "CREATE_NATIVE_ONLY" not in reader_source or "OPEN_LAB" not in reader_source:
    raise SystemExit("Missing native cold-start and before/after logging")
if "new WebView(" in reader_source or "new TextToSpeech(" in reader_source:
    raise SystemExit("Cold-start reader must not initialize WebView or TTS")
if "读屏对照（实验）" in s:
    raise SystemExit("Main window must not open misleading non-cold control activity")
