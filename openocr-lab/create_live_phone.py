#!/usr/bin/env python3
"""Build-time adapter for the isolated CameraX phone-camera Smart Finder app."""
from pathlib import Path
root=Path("openocr-lab")
src=root/"app/src/main/java/com/vobich/bluestar/openocrlab"
def patch(p,a,b,count=1):
    s=p.read_text()
    assert s.count(a)==count,(str(p),a,s.count(a))
    p.write_text(s.replace(a,b))
def write(p,s):
    p.parent.mkdir(parents=True,exist_ok=True)
    p.write_text(s)
p=root/"app/build.gradle.kts"
patch(p,'applicationId = "com.vobich.bluestar.openocrlab.fielddb"','applicationId = "com.vobich.bluestar.smartfinderphone"')
patch(p,'versionCode = 17','versionCode = 6')
patch(p,'versionName = "0.4.8"','versionName = "0.0.6"')
patch(p,'dependencies {\n','''dependencies {
 implementation("androidx.activity:activity-ktx:1.10.1")
 implementation("androidx.camera:camera-camera2:1.4.2")
 implementation("androidx.camera:camera-lifecycle:1.4.2")
 implementation("androidx.camera:camera-view:1.4.2")
''')
write(root/"app/src/main/AndroidManifest.xml",'''<manifest xmlns:android="http://schemas.android.com/apk/res/android" xmlns:tools="http://schemas.android.com/tools">
<uses-permission android:name="android.permission.INTERNET" tools:node="remove"/>
<uses-permission android:name="android.permission.CAMERA"/>
<uses-permission android:name="android.permission.FOREGROUND_SERVICE"/>
<uses-permission android:name="android.permission.FOREGROUND_SERVICE_CAMERA"/>
<uses-permission android:name="android.permission.WAKE_LOCK"/>
<uses-feature android:name="android.hardware.camera.any" android:required="true"/>
<queries><intent><action android:name="android.intent.action.TTS_SERVICE"/></intent></queries>
<application android:label="蓝星智能找店手机实验版 v0.0.6" android:allowBackup="false" android:theme="@android:style/Theme.Material.Light.NoActionBar">
<uses-native-library android:name="libOpenCL.so" android:required="false"/>
<activity android:name=".LiveActivity" android:exported="true" android:configChanges="orientation|screenSize|keyboardHidden"><intent-filter><action android:name="android.intent.action.MAIN"/><category android:name="android.intent.category.LAUNCHER"/></intent-filter></activity>
<service android:name=".LiveService" android:exported="false" android:foregroundServiceType="camera"/>
<service android:name=".GpuWorker" android:exported="false" android:process=":gpu_worker"/>
</application></manifest>
''')
# Add cancellable ORT run options to the frozen detector and recognizer; model behavior stays unchanged.
p=src/"DbLocator.kt"
patch(p,"official:Boolean=true):List<TextLocator.Box>","official:Boolean=true,runOptions:OrtSession.RunOptions?=null):List<TextLocator.Box>")
patch(p,"session.run(mapOf(session.inputNames.single() to input)).use{res->",
      "(if(runOptions==null)session.run(mapOf(session.inputNames.single() to input)) else session.run(mapOf(session.inputNames.single() to input),runOptions)).use{res->")
p=src/"Reader.kt"
patch(p,"forceHorizontal:Boolean=false):Answer","forceHorizontal:Boolean=false,runOptions:OrtSession.RunOptions?=null):Answer")
patch(p,"boxes:List<TextLocator.Box>):List<Answer>","boxes:List<TextLocator.Box>,runOptions:OrtSession.RunOptions?=null):List<Answer>")
patch(p,"session.run(mapOf(session.inputNames.single() to input))",
      "(if(runOptions==null)session.run(mapOf(session.inputNames.single() to input)) else session.run(mapOf(session.inputNames.single() to input),runOptions))",2)
print("Generated CameraX phone-camera adapter; frozen OCR thresholds and model assets unchanged")
