"""Export pinned upstream weights; gate on real rendered text and exact greedy
sequence agreement before building. No substitute or randomly initialized model."""
from pathlib import Path
import os,sys,hashlib,json,copy,time,types
import numpy as np, torch, onnx, onnxruntime as ort, yaml, cv2
from PIL import Image,ImageDraw,ImageFont
from safetensors.torch import load_file
root=Path.cwd()
assets=root/'openocr-lab/app/src/main/assets'
dest=assets/'model-lab';dest.mkdir(exist_ok=True)
torch.set_num_threads(4)
def sha(p):return hashlib.sha256(p.read_bytes()).hexdigest()
def session(p):
    o=ort.SessionOptions();o.intra_op_num_threads=4
    return ort.InferenceSession(str(p),sess_options=o,providers=['CPUExecutionProvider'])
def export(mod,args,path,ins,out,axes):
    mod.eval()
    with torch.no_grad():torch.onnx.export(mod,args,str(path),opset_version=17,dynamo=False,input_names=ins,output_names=[out],dynamic_axes=axes)
    onnx.checker.check_model(str(path))
def sample(t):
    font=ImageFont.truetype('/usr/share/fonts/opentype/noto/NotoSansCJK-Regular.ttc',40)
    im=Image.new('RGB',(int(font.getlength(t))+16,60),'white')
    ImageDraw.Draw(im).text((8,3),t,font=font,fill='black')
    return im
texts=['兰亭面馆','圆满烤串','今世缘国缘小美副食','中医推拿120元','PRICE LIST','一','停车场入口','中华人民共和国中国银行营业时间上午九点至下午五点']
report={}
# SVTRv2 Server: official OpenOCR model, identical CTC vocabulary to frozen baseline.
up=root/'svtr-upstream'
sys.path.insert(0,str(up));os.chdir(up)
from openrec.modeling import build_model
from openrec.preprocess.resize import RecDynamicResize
dictionary=up/'tools/utils/ppocr_keys_v1.txt'
assert dictionary.read_text(encoding='utf-8').splitlines()==(assets/'chars.txt').read_text(encoding='utf-8').splitlines()
chars=['']+dictionary.read_text(encoding='utf-8').splitlines()+[' ']
cfg=yaml.safe_load((up/'configs/rec/svtrv2/svtrv2_ch.yml').read_text())
cfg['Architecture']['Decoder']['out_channels']=len(chars)
model=build_model(cfg['Architecture'])
ck=torch.load(root/'svtr.pth',map_location='cpu',weights_only=False)
sd=ck.get('state_dict',ck)
extra=set(sd)-set(model.state_dict())
assert all(k.startswith(('decoder.before_gtc.','decoder.gtc_head.')) for k in extra),extra
model.load_state_dict({k:v for k,v in sd.items() if k not in extra},strict=True);model.eval()
p=dest/'svtr-server.onnx'
export(model,torch.zeros(1,3,48,320),p,['input'],'output',{'input':{0:'batch',3:'width'},'output':{0:'batch',1:'steps'}})
s=session(p)
def ctc(y):
    ids=y.argmax(-1)[0].tolist()
    return ''.join(chars[i] for k,i in enumerate(ids) if i and (k==0 or i!=ids[k-1]))
rows=[]
for t in texts:
    x=RecDynamicResize([48,320],False)({'image':np.asarray(sample(t))[:,:,::-1].copy()})['image'][None]
    with torch.no_grad():ref=model(torch.from_numpy(x)).numpy()
    got=s.run(None,{'input':x})[0]
    assert ref.shape==got.shape and got.shape[-1]==len(chars) and np.isfinite(got).all()
    assert ctc(ref)==ctc(got),(t,ctc(ref),ctc(got))
    rows.append({'expected':t,'decoded':ctc(got),'width':x.shape[-1]})
assert sum(r['expected']==r['decoded'] for r in rows)>=4,rows
# dynamic batch shape used on device
x=np.repeat(x,2,axis=0)
with torch.no_grad():y=model(torch.from_numpy(x)).numpy()
z=s.run(None,{'input':x})[0];assert np.array_equal(y.argmax(-1),z.argmax(-1))
report['svtr']={'source_sha256':sha(root/'svtr.pth'),'onnx_sha256':sha(p),'cases':rows}
del model,ck,sd,s
os.chdir(root)
sys.path.insert(0,str(root/'script-upstream/E2EOCR'))
from modeling import ScriptMoERecModel,_MoEFFNLayer
from postprocess import ARLabelDecoder
dictpath=root/'script-upstream/E2EOCR/assets/dict.txt'
(dest/'script-chars.txt').write_bytes(dictpath.read_bytes())
decoder=ARLabelDecoder(str(dictpath),True)
weight=root/'script.safetensors'
assert sha(weight)=='60c74a924404b652c3a9550ec370c74d78850151785341729bdac268c014650d'
model=ScriptMoERecModel(decoder.num_classes,max_len=100).eval()
model.load_state_dict(load_file(str(weight)),strict=True)
def x_for(t):
    im=sample(t);w,h=im.size;r=max(1,min(20,round(w/h)))
    w,h=[(64,64),(96,48),(112,40),(128,32)][r-1] if r<=4 else (32*r,32)
    return np.asarray(im.resize((w,h),Image.Resampling.BICUBIC)).astype(np.float32).transpose(2,0,1)[None]/127.5-1
references=[]
with torch.no_grad():
    for t in texts:
        x=x_for(t)
        y=model(torch.from_numpy(x))
        references.append((t,x,decoder(y)[0][0],y.argmax(-1)[0].tolist()))
# Replace tracing-unsafe boolean dispatch by tensor-only mathematically equivalent
# weighted sum of the four experts. Unselected experts have exactly zero weight.
def dense(self,x,memory):
    idx,w=self.router(x,memory)
    routed=torch.zeros_like(x)
    for e,expert in enumerate(self.experts):
        coeff=(w*(idx==e).to(w.dtype)).sum(-1,keepdim=True)
        routed=routed+expert(x)*coeff
    shared=self.shared_expert(x);gate=torch.sigmoid(self.shared_gate(x))
    return gate*shared+(1-gate)*routed
for layer in model.modules():
    if isinstance(layer,_MoEFFNLayer):layer.forward=types.MethodType(dense,layer)
class Step(torch.nn.Module):
    def __init__(self,d):super().__init__();self.d=d
    def forward(self,memory,tokens):
        tgt=self.d.positional_encoding(self.d.embedding(tokens))
        n=tokens.shape[1];pos=torch.arange(n,device=tokens.device)
        mask=torch.where(pos[None,:]>pos[:,None],float('-inf'),0.).unsqueeze(0).unsqueeze(0)
        for layer in self.d.decoder:tgt=layer(tgt,memory,self_mask=mask)
        return torch.softmax(self.d.tgt_word_prj(tgt[:,-1,:]),dim=-1)
step=Step(model.decoder).eval()
encp=dest/'script-encoder.onnx';decp=dest/'script-step.onnx'
dummy=torch.from_numpy(references[0][1])
export(model.encoder,dummy,encp,['image'],'memory',{'image':{2:'height',3:'width'},'memory':{1:'memory_length'}})
with torch.no_grad():mem=model.encoder(dummy)
tokens=torch.tensor([[model.decoder.bos,1,2]],dtype=torch.long)
export(step,(mem,tokens),decp,['memory','tokens'],'prob',{'memory':{1:'memory_length'},'tokens':{1:'prefix_length'}})
enc=session(encp);dec=session(decp)
rows=[]
for t,x,expected,refids in references:
    memory=enc.run(None,{'image':x})[0]
    with torch.no_grad():refmem=model.encoder(torch.from_numpy(x)).numpy()
    assert memory.shape==refmem.shape and np.allclose(memory,refmem,rtol=2e-3,atol=2e-3),(t,memory.shape,refmem.shape)
    ids=[];prefix=[model.decoder.bos]
    for _ in range(100):
        y=dec.run(None,{'memory':memory,'tokens':np.array([prefix],np.int64)})[0]
        assert y.shape==(1,decoder.num_classes-2) and np.isfinite(y).all()
        idx=int(y.argmax(-1)[0]);ids.append(idx)
        if idx==0:break
        prefix.append(idx)
    decoded=''.join(decoder.character[i] for i in ids if i!=0)
    assert ids==refids and decoded==expected,(t,ids,refids,decoded,expected)
    rows.append({'expected':t,'decoded':decoded,'input_shape':list(x.shape),'steps':len(ids)})
assert sum(r['expected']==r['decoded'] for r in rows)>=4,rows
report['scriptmoe']={'source_sha256':sha(weight),'encoder_sha256':sha(encp),'step_sha256':sha(decp),'cases':rows,'routing':'tensor-only equivalent dense evaluation; no claim of sparse speed'}
(root/'model-lab-report.json').write_text(json.dumps(report,ensure_ascii=False,indent=2))
print(json.dumps(report,ensure_ascii=False,indent=2))
