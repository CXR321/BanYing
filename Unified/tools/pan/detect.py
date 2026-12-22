from motion import *
MODELS['person.onnx']='6da88929438cd442e31e45ff4f934dd2d7eb9cf7a423c22885d650ee52550f90'
MODELS['face.onnx']='fd860b650a4377046842c3cd80d01b0b408bdfbdb4acee5759630f82c6ef04a9'
@lru_cache(None)
def detect_session(model):
 opts=ort.SessionOptions()
 opts.intra_op_num_threads=4
 opts.inter_op_num_threads=1
 return ort.InferenceSession(verified(model+'.onnx'),opts,providers=['CPUExecutionProvider'])
def inspect(job):
 base,row,shot,m=job
 dest=base/'objects.json'
 if dest.exists():return
 frames=load_clip(row,shot,True)
 samples=np.unique(np.rint(np.linspace(0,len(frames)-1,9)).astype(int))
 pics=[frames[i] for i in samples]
 x=cv.dnn.blobFromImages(pics,1/255,(512,288),swapRB=True)
 result={}
 for kind in ['face','person']:
  boxes=[]
  model=detect_session(kind)
  for raw in model.run(None,{'images':x})[0]:
   det=raw.T.copy()
   scores=det[:,4]
   det=det[scores>=.16]
   if not len(det):boxes.append([]);continue
   det[:,:2]-=det[:,2:4]*.5
   idx=cv.dnn.NMSBoxes(det[:,:4].tolist(),det[:,4].tolist(),.15,.45)
   det=det[idx]
   det[:,:4]/=[512,288,512,288]
   boxes.append(np.round(det,4).tolist())
  result[kind]=boxes
 save(dest,result)
 print(base.name,flush=True)
if __name__=='__main__':
 for d in sys.argv[1:]:
  for job in jobs(Path(d)):inspect(job)
