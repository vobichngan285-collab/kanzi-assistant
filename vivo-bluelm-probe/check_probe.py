from pathlib import Path
import xml.etree.ElementTree as ET
p=Path("vivo-bluelm-probe")
m=ET.parse(p/"app/src/main/AndroidManifest.xml").getroot()
a="{http://schemas.android.com/apk/res/android}"
assert [x.get(a+"name") for x in m.findall("uses-permission")]==["android.permission.QUERY_ALL_PACKAGES"]
assert not m.findall(".//service") and not m.findall(".//provider") and not m.findall(".//receiver")
assert len(m.findall(".//activity"))==1
j=(p/"app/src/main/java/com/vobich/bluestar/vivoprobe/ProbeActivity.java").read_text()
assert "getInstalledApplications(0)" in j and "FLAG_SYSTEM|ApplicationInfo.FLAG_UPDATED_SYSTEM_APP" in j
assert "if(!c.exported)continue" in j and "if(!match)continue" in j
assert "NO_MODEL_CALL; NO_NETWORK" in j
for x in ["bindService(","startService(","Runtime.getRuntime(","java.net.","android.hardware.camera","AccessibilityService","getContentResolver().query("]:
    assert x not in j,x
assert j.count("startActivityForResult(")==1 and "Intent.ACTION_CREATE_DOCUMENT" in j
print("LOCAL_READONLY_OEM_METADATA_GUARD=PASS")
