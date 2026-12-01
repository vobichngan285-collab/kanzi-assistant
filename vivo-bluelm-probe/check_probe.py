from pathlib import Path
import xml.etree.ElementTree as ET
p=Path("vivo-bluelm-probe")
m=ET.parse(p/"app/src/main/AndroidManifest.xml").getroot()
a="{http://schemas.android.com/apk/res/android}"
assert not m.findall("uses-permission")
assert {x.get(a+"name") for x in m.findall("queries/package")}=={"com.vivo.aiservice","com.vivo.visionaid.builtin","com.vivo.aiengine","com.vivo.agent","com.vivo.ai.base.copilot"}
folder=p/"app/src/main/java/com/vobich/bluestar/vivoprobe"
j=(folder/"ProbeActivity.java").read_text()
r=(folder/"PublicEntryReader.java").read_text()
assert "versionCode 8; versionName '0.0.8'" in (p/"app/build.gradle").read_text()
assert j.count("PublicEntryReader.inspect(")==1
assert j.count("startActivityForResult(")==1 and "Intent.ACTION_CREATE_DOCUMENT" in j
assert "queryIntentActivities(" in r and "MATCH_DEFAULT_ONLY" in r and "setPackage(pkg)" in r
assert "getServiceInfo(" in r and "getActivityInfo(" in r and "checkPermission(" in r
assert "getProtection()" in r and "FLAG_SYSTEM|ApplicationInfo.FLAG_UPDATED_SYSTEM_APP" in r
assert "VisionAidFaceDataProvider" not in r
assert "getDeclaredMethods(" not in r
for f in folder.glob("*.java"):
    s=f.read_text()
    for term in ["bindService(","startService(","startActivity(",".transact(","PathClassLoader","DexClassLoader","Class.forName(","setAccessible(","createPackageContext(","java.net.","Runtime.getRuntime(","getContentResolver().query(","grantUriPermission(","getInstalledApplications(","getInstalledPackages("]:
        assert term not in s,(str(f),term)
print("PUBLIC_ENTRY_METADATA_ONLY_GUARD=PASS")
