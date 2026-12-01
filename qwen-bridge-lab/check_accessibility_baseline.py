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
    "button(root,\"3M. 拍照后直接传给千问",
    "button(root,\"4B. 朗读当前文字",
    "button(root,\"5. 导出完整诊断 TXT",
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

if "findFocus(" in s:
    raise SystemExit("v0.1.10 unsupported focus tree query must not be present in UI replay")
if "ACTION_SEND_MULTIPLE" not in s or "WEB_EXTRACTED" not in s or "void speak(String t)" not in s:
    raise SystemExit("Qwen transport, extraction or TTS baseline missing")
