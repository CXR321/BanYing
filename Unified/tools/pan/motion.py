"""Local judder triage for PanLab. No network or player writes."""
from scan import *
sys.path.insert(0,str(Path('inference').resolve()))
import onnxruntime as ort
from tokenizers import Tokenizer
from functools import lru_cache
from validate import load_clip
MODELS={
 'vision_model_quantized.onnx':'583fd1110a514667812fee7d684952aaf82a99b959760c8d7dca7e0ab9839299',
 'text_model_quantized.onnx':'73baab855d406190da9faa498cfedf65f15cf309f4cc7385b7b032e6d08e5c3a',
 'tokenizer.json':'f7f3b7af117d467b58374797691a6438d3e6b9e9cef800dfd5dced7f697a90cd'}
def verified(name):
 p=Path(os.getenv('PAN_MODELS','clip'))/name
 if hashlib.sha256(p.read_bytes()).hexdigest()!=MODELS[name]:raise RuntimeError('Incorrect model: '+name)
 return str(p)
@lru_cache(None)
def session(model):
 opt=ort.SessionOptions()
 opt.intra_op_num_threads=4
 opt.inter_op_num_threads=1
 return ort.InferenceSession(verified(model+'_model_quantized.onnx'),opt,providers=['CPUExecutionProvider'])
def norm(x):return x/np.maximum(np.linalg.norm(x,axis=-1,keepdims=True),1e-8)
def image_embeds(images):
 inp=(np.stack([cv.resize(x,(224,224),interpolation=cv.INTER_AREA)[:,:,::-1] for x in images]).astype('f')/255-[.48145466,.4578275,.40821073])/[.26862954,.26130258,.27577711]
 return norm(session('vision').run(None,{'pixel_values':inp.transpose(0,3,1,2).copy().astype('f')})[0])
@lru_cache(None)
def text_embed(prompt):
 tok=Tokenizer.from_file(verified('tokenizer.json'))
 if not hasattr(tok,'encode'):tok=tok.compile()
 ids=np.array([tok.encode(prompt).ids],dtype='int64')
 return norm(session('text').run(None,{'input_ids':ids})[0])[0]
def jobs(root):
 seen=set()
 for f in sorted((root/'reviews').glob('*.json')):
  row=read(root/'scans'/f.name)
  for it in read(f):
   for shot in it.get('passes',[]):
    uid=row['id']+'_'+str(round(1000*shot['start']))
    base=root/'shots'/uid
    if uid in seen or not (base/'result.json').exists():continue
    seen.add(uid)
    m=read(base/'result.json')
    if m['reason']=='review':yield base,row,shot,m
def risk(im,axis,step):
 # Compare a held exposure to a half-step of camera displacement.
 # Dimensions are fractions of a 960px frame, not headset pixels.
 a=cv.cvtColor(im,cv.COLOR_BGR2GRAY).astype('f')
 a=cv.GaussianBlur(a,(5,5),.8)
 dx=step*(1-axis)/2;dy=step*axis/2
 b=cv.warpAffine(a,np.float32([[1,0,dx],[0,1,dy]]),(960,540),borderMode=cv.BORDER_REFLECT)
 err=np.abs(b-a)[14:-14,16:-16]
 lum=(a+b)[14:-14,16:-16]/2
 visibility=np.minimum(err/(lum+27.)**.62,3.)
 tiles=visibility.reshape(16,32,29,32).mean((1,3))
 # Blend upper-quartile structure and spatial coverage. Ignore one bright detail.
 return [float(np.mean(tiles)),float(np.quantile(tiles,.8)),float(np.mean(tiles>.11))]
def extract(job):
 base,row,shot,m=job
 out=base/'evidence.npz'
 if out.exists():return
 a=load_clip(row,shot,True)
 path=np.load(base/'motion.npz')['curve']
 samples=np.unique(np.rint(np.linspace(0,len(a)-1,9)).astype(int))
 frames=a[samples]
 v=np.abs(np.gradient(path))
 evidence=[risk(a[i],m['axis'],v[i]) for i in samples]
 groups=[image_embeds(frames)]
 for x in [0,210,420]:
  groups.append(image_embeds(frames[::2,:,x:x+540]))
 feats=np.vstack(groups)
 np.savez(out,emb=feats,idx=samples,v=v[samples],contrast=evidence)
 strip=np.vstack([np.hstack([cv.resize(frame,(256,144),interpolation=cv.INTER_AREA) for frame in frames[i:i+3]]) for i in (0,3,6)])
 cv.imwrite(str(base/'grid.jpg'),strip)
 print(base.name,flush=True)
if __name__=='__main__':
 for name in sys.argv[1:]:
  for job in jobs(Path(name)):extract(job)
