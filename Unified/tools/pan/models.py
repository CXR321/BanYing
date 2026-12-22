"""Fetch public weights for a fresh machine. No media is sent."""
import urllib.request
from detect import MODELS,verified
urls={
 'face.onnx':'deepghs/anime_face_detection/resolve/main/face_detect_v1.4_n/model.onnx',
 'person.onnx':'deepghs/anime_person_detection/resolve/main/person_detect_v1.3_s/model.onnx',
 'tokenizer.json':'Xenova/clip-vit-base-patch32/resolve/main/tokenizer.json',
 'text_model_quantized.onnx':'Xenova/clip-vit-base-patch32/resolve/main/onnx/text_model_quantized.onnx',
 'vision_model_quantized.onnx':'Xenova/clip-vit-base-patch32/resolve/main/onnx/vision_model_quantized.onnx'}
if __name__=='__main__':
 import os,hashlib
 from pathlib import Path
 base=os.getenv('PAN_HUB','https://huggingface.co').rstrip('/')
 Path('clip').mkdir(exist_ok=True)
 for name,path in urls.items():
  dest=Path('clip')/name
  if not dest.exists():
   with urllib.request.urlopen(base+'/'+path,timeout=90) as r:data=r.read(100000000)
   if hashlib.sha256(data).hexdigest()!=MODELS[name]:raise RuntimeError('Unexpected hash '+name)
   dest.write_bytes(data)
  print(verified(name))
