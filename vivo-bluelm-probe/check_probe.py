from pathlib import Path
import xml.etree.ElementTree as ET
import subprocess,tempfile
p=Path("vivo-bluelm-probe")
m=ET.parse(p/"app/src/main/AndroidManifest.xml").getroot()
a="{http://schemas.android.com/apk/res/android}"
assert not m.findall("uses-permission")
assert [x.get(a+"name") for x in m.findall("queries/package")]==["com.vivo.aiservice"]
folder=p/"app/src/main/java/com/vobich/bluestar/vivoprobe"
j=(folder/"ProbeActivity.java").read_text()
r=(folder/"CapabilityReader.java").read_text()
d=(folder/"DexDeclarations.java").read_text()
assert "versionCode 5; versionName '0.0.5'" in (p/"app/build.gradle").read_text()
assert j.count("bindService(new Intent().setComponent(component)")==1
assert j.count("CapabilityReader.query(")==1 and "expected.equals(actual)" in j
assert "2.3.65.52" in j and "TIMEOUT_STOP_NO_RETRY" in j and "startedOnce" in j
assert r.count("info.invoke(client)")==1 and r.count('getMethod("getServiceInfo")')==1
assert r.count('getMethod("asInterface",IBinder.class)')==1
assert "f.canWrite()" in r and "FLAG_SYSTEM|ApplicationInfo.FLAG_UPDATED_SYSTEM_APP" in r
for term in [".transact(","setAccessible(","createPackageContext(","DexClassLoader","java.net.","Runtime.getRuntime(","visionDetectSyn(","visionDetectAsync(","parseTextSyn(","parseTextAsync("]:
    assert term not in j+r,term
assert j.count("startActivityForResult(")==1
print("CAPABILITY_QUERY_GUARD=PASS")
# Pure Java parser compile and malformed-input regression.
with tempfile.TemporaryDirectory() as tmp:
    src=Path(tmp)/"ParserCheck.java"
    src.write_text('''package com.vobich.bluestar.vivoprobe;
    public class ParserCheck {public static void main(String[] a)throws Exception{
        try{DexDeclarations.parse(new byte[112],new StringBuilder(),new java.util.HashSet<>());throw new AssertionError("bad magic accepted");}
        catch(java.io.IOException expected){}
    }}''')
    subprocess.run(["javac","-d",tmp,str(folder/"DexDeclarations.java"),str(src)],check=True)
    subprocess.run(["java","-cp",tmp,"com.vobich.bluestar.vivoprobe.ParserCheck"],check=True)
print("DECLARATION_ONLY_GUARD=PASS")

# Ensure new parser handles both class field lists and public method declarations.
# Construct an isolated minimal DEX-shaped fixture containing a data class with one
# public static field, one private instance field, and a constructor, plus an interface.
import struct
def fixture():
    strings=["Lcom/vivo/aiservice/jovikit/cv/VisionInfo;","Lcom/vivo/aiservice/jovikit/cv/ICVResponse;","Ljava/lang/String;","V","I","NAME","imageType","<init>","onResult","VI"]
    u=lambda x:struct.pack("<I",x)
    h=lambda x:struct.pack("<H",x)
    b=bytearray(112)
    b[:8]=bytes([100,101,120,10,48,51,53,0])
    def alloc(data):
        pos=len(b);b.extend(data);return pos
    stringoff=alloc(bytes(4*len(strings)))
    typeoff=alloc(b"".join(u(i) for i in range(5)))
    protooff=alloc(bytes(24))
    fieldoff=alloc(h(0)+h(2)+u(5)+h(0)+h(4)+u(6))
    methodoff=alloc(h(0)+h(0)+u(7)+h(1)+h(1)+u(8))
    classoff=alloc(bytes(64))
    params=alloc(u(1)+h(4)+h(0))
    for i,s in enumerate(strings):
        off=alloc(bytes([len(s)])+s.encode()+bytes([0]))
        struct.pack_into("<I",b,stringoff+4*i,off)
    struct.pack_into("<III",b,protooff,3,3,0)
    struct.pack_into("<III",b,protooff+12,9,3,params)
    # sf, inf, direct, virtual; field indices reset; private instance field.
    data1=alloc(bytes([1,1,1,0,0,9,1,2,0,1,0]))
    data2=alloc(bytes([0,0,0,1,1,1,0]))
    struct.pack_into("<III",b,classoff,0,1,0)
    struct.pack_into("<I",b,classoff+24,data1)
    struct.pack_into("<III",b,classoff+32,1,0x201,0)
    struct.pack_into("<I",b,classoff+56,data2)
    struct.pack_into("<III",b,32,len(b),112,0x12345678)
    for off,n,pos in [(56,len(strings),stringoff),(64,5,typeoff),(72,2,protooff),(80,2,fieldoff),(88,2,methodoff),(96,2,classoff)]:
        struct.pack_into("<II",b,off,n,pos)
    return b
with tempfile.TemporaryDirectory() as tmp:
    f=Path(tmp)/"fixture.dex";f.write_bytes(fixture())
    src=Path(tmp)/"StructureCheck.java"
    src.write_text('''package com.vobich.bluestar.vivoprobe;
    public class StructureCheck {public static void main(String[] a)throws Exception{
        StringBuilder s=new StringBuilder();java.util.Set<String> found=new java.util.HashSet<>();
        DexDeclarations.parse(java.nio.file.Files.readAllBytes(java.nio.file.Paths.get(a[0])),s,found);
        String t=s.toString();
        for(String v:new String[]{"DATA_CLASS ","FIELD NAME : Ljava/lang/String;","FIELD imageType : I","METHOD <init>() -> V","INTERFACE ","METHOD onResult(I) -> V"})
            if(!t.contains(v))throw new AssertionError(v+" missing from "+t);
        if(found.size()!=2)throw new AssertionError("wrong found count");
    }}''')
    subprocess.run(["javac","-d",tmp,str(folder/"DexDeclarations.java"),str(src)],check=True)
    subprocess.run(["java","-cp",tmp,"com.vobich.bluestar.vivoprobe.StructureCheck",str(f)],check=True)
print("DATA_CLASS_AND_CALLBACK_DECLARATION_REGRESSION=PASS")
