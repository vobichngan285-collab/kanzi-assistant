"""Offline diagnostic: compare archived exact GPU input with ORT CPU argmax.
Usage: python cpu_replay.py DIAGNOSTICS.zip BASELINE.apk
Dependencies: numpy, onnxruntime. Never modifies phone or normal OCR output.
CPU agreement is not human ground truth.
"""
import hashlib, json, sys, zipfile
import numpy as np
import onnxruntime as ort
with zipfile.ZipFile(sys.argv[2]) as apk:
    model=apk.read("assets/rep.onnx")
    chars=[""]+apk.read("assets/chars.txt").decode("utf-8").splitlines()+[" "]
opts=ort.SessionOptions()
opts.intra_op_num_threads=4
sess=ort.InferenceSession(model,opts,providers=["CPUExecutionProvider"])
def text(ids):
    out=[];last=-1
    for v in ids:
        i=int(v)
        if i and i!=last:out.append(chars[i] if 0<=i<len(chars) else "<INVALID>")
        last=i
    return "".join(out)
with zipfile.ZipFile(sys.argv[1]) as z:
    files=set(z.namelist())
    for n in sorted(files):
        if not n.endswith("_input.json"):continue
        try:
            base=n[:-len("_input.json")]
            info=json.loads(z.read(n))
            raw=z.read(base+"_input.f32")
            assert hashlib.sha256(raw).hexdigest()==info["sha256"]
            x=np.frombuffer(raw,dtype="<f4").reshape(info["shape"])
            out=sess.run(None,{sess.get_inputs()[0].name:x})[0]
            ids=out.argmax(axis=-1)
            record={"batch":base,"ids":info["ids"],"cpu_text":[text(row) for row in ids]}
            if base+"_output.json" in files:
                oi=json.loads(z.read(base+"_output.json"))
                y=z.read(base+"_output.f32")
                assert hashlib.sha256(y).hexdigest()==oi["sha256"]
                gpu=np.frombuffer(y,dtype="<f4").reshape(oi["shape"])[...,0]
                valid=np.isfinite(gpu)&(gpu>=0)&(gpu<len(chars))&(gpu==np.floor(gpu))
                record["gpu_invalid_indices"]=int((~valid).sum())
                if valid.all():
                    record["gpu_text"]=[text(row) for row in gpu]
                    if gpu.shape==ids.shape:record["index_agreement"]=float((gpu==ids).mean())
                    record["real_rows_text_equal"]=[a==b for a,b in zip(record["cpu_text"][:len(info["ids"])],record["gpu_text"][:len(info["ids"])])]
            else:record["gpu_output_missing"]=True
            print(json.dumps(record,ensure_ascii=False))
        except Exception as exc: print(json.dumps({"batch":n,"error":str(exc)},ensure_ascii=False))
