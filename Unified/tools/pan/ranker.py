from motion import *
POS=['an anime landscape background painting','a scenic wide establishing shot in a japanese anime','an anime background of buildings and architecture','a detailed empty interior background in anime','an anime background of the sky and scenery','a distant wide shot of a landscape with tiny figures','an anime background painting of a city or a street','an anime background of a room with shelves and furniture']
NEG=['a close up of an anime character','an anime character face and eyes','the body of a person in an anime','anime characters in the foreground','a screenshot of people talking in a japanese cartoon','a close up of a hand or legs in anime','a cartoon animal mascot or a cute creature','a character portrait in an anime','a crowd of anime people','a close up of a person from behind']
OTHER=['a page of handwritten japanese letters','a close up of a timetable or a printed list of text','a picture of a wild animal','an anime title card with text credits and logos','anime end credits text','an extreme close up of an object in anime','a close up of a cartoon toy or doll']
@lru_cache(None)
def prototypes():
 return [np.array([text_embed(p) for p in prompts]) for prompts in [POS,NEG,OTHER]]
ANIMAL=['a wild animal in a forest','a large animal in the foreground of an anime','an injured creature or beast','a close up of an animal']
def measure(z,seconds):
 emb=z['emb']
 p,n,o=[np.sort(100*emb@g.T,axis=1)[:,-2:].mean(1) for g in prototypes()]
 animals=np.stack([text_embed(t) for t in ANIMAL])
 animal=100*((emb@prototypes()[0].T).max(axis=1)-(emb@animals.T).max(axis=1))
 margin=p-n
 m=margin[:9];part=margin[9:]
 v=z['v'];mean,q80,area=z['contrast'].T
 # A heuristic for ranking, not a probability. Velocity normalized to image width.
 response=(.5*mean+.5*q80)*np.sqrt(v/6)*(.65+.35*area)
 score=round(float(100*(1-np.exp(-2*np.median(response)*min(1,np.sqrt(seconds/1.5))))),1)
 return dict(risk=score,step=round(float(np.median(v)),2),area=round(float(np.median(area)),2),
             animal=round(float(np.median(animal)),2),median=round(float(np.median(m)),2),worst=round(float(np.min(m)),2),
             crop=round(float(np.percentile(part,10)),2),misc=round(float(np.min((p-o)[:9])),2))
def decide(stats,objects):
 faces=sum(any(t[4]>.35 and t[2]*t[3]>.0025 for t in frame) for frame in objects['face'])
 people=sum(any(t[4]>.65 and t[2]*t[3]>.09 for t in frame) for frame in objects['person'])
 small=sum(any(t[4]>.35 for t in frame) for frame in objects['face'])
 if faces or people:return 'foreground'
 if small>=2:return 'crowd'
 if stats['animal']<0:return 'creature'
 if stats['misc']<0:return 'detail'
 if stats['median']<.7 or stats['worst']<=0 or stats['crop']<0:return 'uncertain'
 if stats['risk']<35:return 'low'
 return 'priority'

def predict(base,m):
 with np.load(base/'evidence.npz') as z:result=measure(z,m['end']-m['start'])
 objects=read(base/'objects.json')
 result['reason']=decide(result,objects)
 return result
if __name__=='__main__':
 for name in sys.argv[1:]:
  for base,row,shot,m in jobs(Path(name)):
   r=predict(base,m)
   save(base/'priority.json',r)
   print(base.name,*r.values())
