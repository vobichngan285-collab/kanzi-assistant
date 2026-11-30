import base64, hashlib, io, json, pathlib, re, subprocess, time, urllib.request
from huggingface_hub import HfApi, hf_hub_download
from PIL import Image, ImageDraw, ImageFont

out=pathlib.Path("quality-report");out.mkdir(exist_ok=True)
meta=json.loads(pathlib.Path("host-report/weights.json").read_text())
repo,rev=meta["repo"],meta["revision"]
info=HfApi().model_info(repo,revision=rev,files_metadata=True)
assert info.sha==rev
names=["Qwen3VL-2B-Instruct-Q4_K_M.gguf","mmproj-Qwen3VL-2B-Instruct-F16.gguf","Qwen3VL-2B-Instruct-Q8_0.gguf"]
weights={}
for name in names:
    m=next(x for x in info.siblings if x.rfilename==name)
    assert m.lfs and m.lfs.sha256 and m.size
    p=pathlib.Path(hf_hub_download(repo,name,revision=rev,local_dir="weights"))
    with p.open("rb") as f: sha=hashlib.file_digest(f,"sha256").hexdigest()
    assert sha==m.lfs.sha256 and p.stat().st_size==m.size
    if name!=names[2]:
        original=next(x for x in meta["files"] if x["name"]==name)
        assert sha==original["sha256"] and p.stat().st_size==original["bytes"]
    weights[name]={"sha256":sha,"bytes":m.size}
COPY="清晨，社区图书馆开放了。管理员先整理书架，再核对借阅记录。上午九点，三位读者来到阅览室。第一位查找历史书，第二位借走一本植物图鉴，第三位归还两本小说。午后，志愿者检查窗户和照明设备，记录了编号5931。闭馆前，工作人员核对登记表，确认物品数量无误。"
ARTICLE="先帝创业未半而中道崩殂，今天下三分，益州疲弊，此诚危急存亡之秋也。"
rows=["服务价目表","肩颈护理 38元","足部护理 65元","编号 5931"]
im=Image.new("RGB",(896,640),"white");d=ImageDraw.Draw(im)
font=ImageFont.truetype("/usr/share/fonts/opentype/noto/NotoSansCJK-Regular.ttc",48)
for i,line in enumerate(rows):d.text((70,65+i*120),line,font=font,fill="black")
def media(im):
    f=io.BytesIO();im.save(f,format="PNG")
    return {"type":"image_url","image_url":{"url":"data:image/png;base64,"+base64.b64encode(f.getvalue()).decode()}}
def post(path,obj):
    req=urllib.request.Request("http://127.0.0.1:8081"+path,data=json.dumps(obj).encode(),headers={"Content-Type":"application/json"})
    with urllib.request.urlopen(req,timeout=240) as f:return json.load(f)
def params(profile,image):
    if profile=="greedy":return {"temperature":0}
    if profile=="generation_config":return dict(temperature=0.7,top_k=20,top_p=0.8,repeat_penalty=1.0,presence_penalty=0.0,frequency_penalty=0.0,min_p=0.0,seed=42)
    return dict(temperature=0.7 if image else 1.0,top_k=20 if image else 40,top_p=0.8 if image else 1.0,repeat_penalty=1.1 if profile=="repeat11" else 1.0,presence_penalty=1.5 if image else 2.0,frequency_penalty=0.0,min_p=0.0,seed=42)
def norm(s):return re.sub(r"\s+","",s)
def repeat(s):
    best=0
    for n in range(3,min(100,len(s)//3)+1):
        chain=0
        for i in range(n,len(s)):
            chain=chain+1 if s[i]==s[i-n] else 0
            if chain>=2*n:best=max(best,chain+n)
    return best
report={"repo":repo,"revision":rev,"weights":weights,"tests":[],"audits":[],"scope":"Host CPU Q4/Q8 controls, not Android performance. Quality failures are recorded, not hidden or automatically treated as build failures."}
def save(): (out/"quality.json").write_text(json.dumps(report,ensure_ascii=False,indent=2))
def run(quant,budget,profiles):
    name=names[0] if quant=="Q4" else names[2]
    args=["host-build/bin/llama-server","-m","weights/"+name,"--mmproj","weights/"+names[1],"--host","127.0.0.1","--port","8081","-ngl","0","--no-mmproj-offload","-t","4","-c","4096","-np","1"]
    if budget:args+=["--image-max-tokens",str(budget)]
    with (out/f"server-{quant}-{budget}.log").open("w") as log:
        p=subprocess.Popen(args,stdout=log,stderr=subprocess.STDOUT)
        try:
            for _ in range(120):
                if p.poll() is not None:raise RuntimeError("server exited")
                try:
                    with urllib.request.urlopen("http://127.0.0.1:8081/health",timeout=2) as f:
                        if f.status==200:break
                except Exception:pass
                time.sleep(1)
            else:raise RuntimeError("health timeout")
            rendered=post("/apply-template",{"messages":[{"role":"user","content":"你好"}]})["prompt"]
            ids=post("/tokenize",{"content":"<|im_end|><|endoftext|>","add_special":False,"parse_special":True})["tokens"]
            audit={"quant":quant,"budget":budget,"rendered":rendered,"template_exact":rendered=="<|im_start|>user\n你好<|im_end|>\n<|im_start|>assistant\n","eos_ids":ids,"eos_match":ids==[151645,151643]}
            report["audits"].append(audit);save()
            tests=[("copy","逐字复述下列文字，不增加任何内容："+COPY,COPY),("article","请背诵《出师表》第一段原文，不要解释。",None),("document",[media(im),{"type":"text","text":"按从上到下的正常阅读顺序逐字转录图片中的文字和数字，不要分析，不要补充，不要编造。若没有文字，只输出无文字。"}],"".join(rows)),("blank",[media(Image.new("RGB",(896,640),"white")),{"type":"text","text":"图片没有文字时，只输出无文字。"}],"无文字")]
            if budget:tests=tests[2:3]
            for profile in profiles:
                for label,content,expected in tests:
                    image=isinstance(content,list)
                    body={"messages":[{"role":"user","content":content}],"max_tokens":384,"stream":False,"cache_prompt":False,**params(profile,image)}
                    started=time.monotonic()
                    obj=post("/v1/chat/completions",body);choice=obj["choices"][0];s=choice["message"]["content"] or ""
                    row={"quant":quant,"budget":budget,"profile":profile,"test":label,"params":params(profile,image),"answer":s,"finish":choice.get("finish_reason"),"elapsed_s":round(time.monotonic()-started,3),"usage":obj.get("usage"),"timings":obj.get("timings"),"repeated_span_chars":repeat(s),"exact":None if expected is None else norm(s)==norm(expected),"article_prefix_correct":norm(s).startswith(norm(ARTICLE)) if label=="article" else None}
                    report["tests"].append(row);save();print(json.dumps({k:v for k,v in row.items() if k!="answer"},ensure_ascii=False),flush=True)
        finally:
            p.terminate()
            try:p.wait(timeout=10)
            except subprocess.TimeoutExpired:p.kill();p.wait()
run("Q4",0,["greedy","official","generation_config","repeat11"])
run("Q8",0,["official"])
for budget in (1024,512,256):run("Q4",budget,["official"])
report["completed"]=True
save()
print("completed quality matrix",len(report["tests"]),flush=True)
