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
d=(folder/"DexDeclarations.java").read_text()
assert "a.publicSourceDir" in j and "a.splitPublicSourceDirs" in j and "FLAG_SYSTEM|ApplicationInfo.FLAG_UPDATED_SYSTEM_APP" in j
assert "classes([0-9]+)?" in d and "MAX_DEX" in d
assert "ICVRequest;" in d and "INLPRequest;" in d and "if((access&1)!=0)" in d
for term in ["bindService(","startService(",".transact(","DexClassLoader","Class.forName(","java.net.","Runtime.getRuntime("]:
    assert term not in j+d,term
assert j.count("startActivityForResult(")==1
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
