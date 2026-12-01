from pathlib import Path
import xml.etree.ElementTree as ET
p=Path("vivo-bluelm-probe")
m=ET.parse(p/"app/src/main/AndroidManifest.xml").getroot()
a="{http://schemas.android.com/apk/res/android}"
assert not m.findall("uses-permission")
assert {x.get(a+"name") for x in m.findall("queries/package")}=={"com.vivo.visionaid","com.vivo.visionaid.builtin"}
activities=m.findall("application/activity")
assert any(x.get(a+"name")==".OcrActivity" and x.get(a+"process")==":ocr" and x.get(a+"exported")=="false" for x in activities)
assert "applicationId 'com.vobich.bluestar.vivovisionprobe'" in (p/"app/build.gradle").read_text()
folder=p/"app/src/main/java/com/vobich/bluestar/vivoprobe"
ocr=(folder/"OcrActivity.java").read_text()
assert "APK_HASH_MISMATCH_STOP" in ocr and ocr.index("APK_HASH_MISMATCH_STOP")<ocr.index("new DexClassLoader")
assert 'setReadOnly()' in ocr and 'new File(getCodeCacheDir()' in ocr
assert 'Bitmap.createBitmap(' in ocr and '蓝星视觉实验 12345' in ocr
assert 'init.invoke(null,' in ocr and '"cpu",4,1' in ocr
assert 'INIT_NONZERO_STOP_NO_RETRY' in ocr and ocr.count('run.invoke(null,bitmap)')==1
for name in ['ProbeActivity.java','OcrActivity.java','VisionInventory.java']:
    s=(folder/name).read_text()
    for term in ['bindService(','startService(','transact(','setAccessible(','createPackageContext(','java.net.','Runtime.getRuntime(','getContentResolver().query(','grantUriPermission(','getInstalledApplications(','getInstalledPackages(']:
        assert term not in s,(name,term)
assert "ACTION_OPEN_DOCUMENT" in ocr and "ACTION_CREATE_DOCUMENT" in (folder/"ProbeActivity.java").read_text()
print("LOCAL_OCR_CONSENT_HASH_AND_NO_PERMISSION_GUARD=PASS")
