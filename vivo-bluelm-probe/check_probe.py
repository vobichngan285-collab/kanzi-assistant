from pathlib import Path
import xml.etree.ElementTree as ET
p=Path("vivo-bluelm-probe")
m=ET.parse(p/"app/src/main/AndroidManifest.xml").getroot()
a="{http://schemas.android.com/apk/res/android}"
assert not m.findall("uses-permission")
assert [x.get(a+"name") for x in m.findall("queries/package")]==["com.vivo.aiservice"]
assert not m.findall(".//service") and not m.findall(".//provider") and not m.findall(".//receiver")
assert len(m.findall(".//activity"))==1
j=(p/"app/src/main/java/com/vobich/bluestar/vivoprobe/ProbeActivity.java").read_text()
assert 'private static final String[] TARGETS={' in j
assert 'com.vivo.aiservice.jovikit.cv.JovikitCvService' in j
assert 'com.vivo.aiservice.jovikit.nlp.JovikitNlpService' in j
assert 'new Intent().setComponent(component)' in j
assert j.count('=bindService(')==1 and j.count('unbindService(')==1
assert '!s.exported||!s.enabled' in j and 's.permission!=null&&!s.permission.isEmpty()' in j
assert 'FLAG_SYSTEM|ApplicationInfo.FLAG_UPDATED_SYSTEM_APP' in j
assert 'binder.getInterfaceDescriptor()' in j and 'TIMEOUT_MS=6000L' in j
assert 'SECURITY_DENIED' in j and 'NULL_BINDING' in j and 'onStop()' in j
for x in ["startService(","Runtime.getRuntime(","java.net.","android.hardware.camera","AccessibilityService","getContentResolver().query(",".transact(","Parcel.obtain(","LLMService","LVMService","getInstalledApplications("]:
    assert x not in j,x
assert j.count("startActivityForResult(")==1 and "Intent.ACTION_CREATE_DOCUMENT" in j
print("TWO_PUBLIC_JOVIKIT_BOUNDED_BIND_METADATA_GUARD=PASS")
