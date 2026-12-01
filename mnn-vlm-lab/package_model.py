from pathlib import Path
from huggingface_hub import hf_hub_download
import hashlib, zipfile
repo="taobao-mnn/Qwen3-VL-2B-Instruct-MNN"
revision="9e49ec71ded22500a997ed0f9961e1e92b85bbc9"
expected={
"config.json":(605,"1ed5c6e65459fdc4b0c33319715b763005013ba8580dd3c687bd2651546ca2a4"),
"llm_config.json":(6445,"5408721c81cc9a7ea8aa485a0652e5e1a47dd5ea5bbd5af2e1f16bc4f6358699"),
"tokenizer.txt":(3193555,"7119de4966cc6a8ae87d7f083e65b315282d06c3122fdd41ce783fdd2d3c1ca2"),
"llm.mnn":(462464,"c2286f60cbd56a82f26bfeac92f6a96e9690889b1939346abfe9e1fae996a8f3"),
"llm.mnn.weight":(1231860194,"1554f9ce71743b56c2d7fba4cb0c2a31c7cddf4f21e1a2ff5a2e85b9a316a29f"),
"visual.mnn":(502512,"c489c1f65dc6aa5bcee42b3e291f7987df1111423c1fe570d0f3394e1207d2bb"),
"visual.mnn.weight":(238226780,"9feb04848cafad1117a510b43d6c2b58d6c31bef1040598156d266f9b42f581f"),
}
def digest(stream):
    h=hashlib.sha256(); size=0
    while b:=stream.read(1024*1024):
        h.update(b);size+=len(b)
    return size,h.hexdigest()
out=Path("model-release");out.mkdir(exist_ok=True)
dest=out/"BlueStar_MNN_Qwen3VL_2B_9e49ec71.zip"
with zipfile.ZipFile(dest,"w",compression=zipfile.ZIP_STORED,allowZip64=True) as z:
    for name, want in expected.items():
        p=Path(hf_hub_download(repo,name,revision=revision))
        with p.open("rb") as s: assert digest(s)==want,name
        z.write(p,name)
with zipfile.ZipFile(dest) as z:
    assert set(z.namelist())==set(expected)
    for name,want in expected.items():
        with z.open(name) as s: assert digest(s)==want,name
with dest.open("rb") as s: size,sha=digest(s)
assert size<2*1024**3
(out/"MODEL_SHA256SUMS.txt").write_text(f"{sha}  {dest.name}\n")
(out/"MODEL_SOURCE.txt").write_text(f"Unmodified official model files: https://huggingface.co/{repo}/tree/{revision}\nSource revision: {revision}\nZIP size: {size}\nSee upstream license and model card.\n")
print("MODEL_ZIP_VERIFIED",size,sha)
