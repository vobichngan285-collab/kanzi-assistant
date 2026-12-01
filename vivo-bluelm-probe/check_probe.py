from pathlib import Path
import xml.etree.ElementTree as ET
p=Path("vivo-bluelm-probe")
a="{http://schemas.android.com/apk/res/android}"
m=ET.parse(p/"app/src/main/AndroidManifest.xml").getroot()
assert not m.findall("uses-permission")
assert {x.get(a+"name") for x in m.findall("queries/package")}=={"com.vivo.visionaid","com.vivo.visionaid.builtin"}
assert any(x.get(a+"name")==".OcrActivity" and x.get(a+"process")==":ocr" and x.get(a+"exported")=="false" for x in m.findall("application/activity"))
assert any(x.get(a+"name")==".CaptureProvider" and x.get(a+"exported")=="false" and x.get(a+"grantUriPermissions")=="true" for x in m.findall("application/provider"))
assert "versionCode 2; versionName '0.0.2'" in (p/"app/build.gradle").read_text()
folder=p/"app/src/main/java/com/vobich/bluestar/vivoprobe"
ocr=(folder/"OcrActivity.java").read_text()
assert "APK_HASH_MISMATCH_STOP" in ocr and ocr.index("APK_HASH_MISMATCH_STOP")<ocr.index("new DexClassLoader")
assert 'pi.applicationInfo.publicSourceDir' in ocr and 'setReadOnly()' in ocr
assert '"cpu",4,1' in ocr and ocr.count('run.invoke(null,bitmap)')==1
assert 'INIT_NONZERO_STOP_NO_RETRY' in ocr and 'offlineOcrRectify' in ocr and 'mRec' in ocr
assert 'ACTION_IMAGE_CAPTURE' in ocr and 'ACTION_OPEN_DOCUMENT' in ocr and 'setTargetSize' in ocr
assert '!v.isNetworkConnectionRequired()' in ocr and 'revokeUriPermission(' in ocr
assert 'REUSE_VERIFIED_ENGINE_SAME_PROCESS' in ocr
for name in ['ProbeActivity.java','OcrActivity.java','VisionInventory.java','CaptureProvider.java']:
    s=(folder/name).read_text()
    for term in ['bindService(','startService(','transact(','setAccessible(','createPackageContext(','java.net.','Runtime.getRuntime(','getInstalledApplications(','getInstalledPackages(']:
        assert term not in s,(name,term)
assert "ACTION_CREATE_DOCUMENT" in (folder/"ProbeActivity.java").read_text()
print("V002_LOCAL_OCR_PHOTO_TTS_HASH_AND_PERMISSION_GUARD=PASS")
