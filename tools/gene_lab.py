from pathlib import Path
import base64, uuid, json, io, math
from itertools import product
from PIL import Image

root=Path(__file__).resolve().parents[1]
src=root/'art/genetics/Gene-Modifier-Plain-Glass.bbmodel'
dst=src.with_name('Gene-Modifier-Lab.bbmodel')
m=json.loads(src.read_text())
im=Image.open(io.BytesIO(base64.b64decode(m['textures'][0]['source'].split(',')[1]))).convert('RGBA')
def draw(tile, x,y, pal):
    for j,row in enumerate(tile.split()):
        for i,c in enumerate(row):
            im.putpixel((x+i,y+j),tuple(bytes.fromhex(pal[int(c)]))+(255,))

# One-pixel seams and crisp clean panels keep the quartz / iron palette Minecraft-scale.
draw('11222221 23333332 23333332 23333332 23333332 23333332 23333332 22222221',0,0,['929da6','b1bec6','ccd7dd','dbe4e7'])
draw('01222210 13333331 23343332 23333332 23333332 23333432 13333331 01222210',8,0,['73828e','9eadb7','b5c2ca','dce5e8','e6edf0'])
draw('01111110 12222221 12333321 12222221 12222221 12222221 12222221 00000000',0,8,['1c2834','273645','334654','405666'])
draw('00000000 12333321 23333332 23333332 23333332 23333332 12222221 00000000',8,8,['748797','9cabb7','b9c7cf','ced9dd'])
draw('01111110 12222221 22222222 22222222 22222222 22222222 12222221 01111110',0,16,['14212d','1b2b38','243744'])
draw('01000010 01111110 01111110 01111110 02111120 01111110 00000000 22222222',8,16,['172936','284553','63bace'])
for y in range(26,32):
 for x in range(6): im.putpixel((x,y),(39,82,116,80))
def sw(i,h):
 x=22+2*(i%5);y=2*(i//5)
 for j in range(y,y+2):
  for k in range(x,x+2): im.putpixel((k,j),tuple(bytes.fromhex(h))+(255,))
# Cooler apparatus and subdued window-interior lights. Orange fasteners are gone.
for i,h in {0:'9eaeb9',1:'546570',2:'435562',3:'1c2a39',4:'c3d4da',5:'173143',6:'91a9b6',7:'c7d8df',8:'4eb8db',9:'b8f3f9',10:'274e6b',11:'182d47',12:'31496d',13:'547fb0',14:'b1ccf2',15:'4c9bbb',16:'c6e2e9',17:'59889d'}.items(): sw(i,h)
draw('000000000000 011111111110 011111111110 012321111110 011111111110 011111232110 011111111110 012222222110 011111111110 000000000000',20,16,['13232e','213b4a','66c0de','a5eef5'])
base={'rear platform','chamber plinth','sample platform','platform bridge','computer platform'}
for e in m['elements']:
 n=e['name']; f,t=e['from'],e['to']
 if n in base:
  t[1]=max(1.75,t[1])
 if n=='grille slot':
  f[1],t[1]=1.75,1.875
 if n=='CRT body':
  t[2]=.75
 if n=='CRT back':
  f[:]=[-14.75,10.15,.75]
  t[:]=[-12.25,14.75,2.75]
 if n=='rear vent':
  f[2],t[2]=.11,.65
 if n=='bezel':
  f[2]=-1.3
 if n=='status LED':
  f[0],t[0]=-10.26,-9.85
 if n=='machined door rails':
  f[1] -= .035
  t[1] += .13
  if f[0]<0: f[0]-=.15
  else: t[0]+=.15
 if n=='Tinted glass':
  e['faces']['up']['uv']=[0.25,26.25,5.75,31.75]

from copy import deepcopy
chamber=m['outliner'][0]
for n,rect in [('hatch inset light L',[-5.26,-5.04]),('hatch inset light R',[5.04,5.26])]:
 e=deepcopy(next(e for e in m['elements'] if e['name']=='window gasket left'))
 e.update(name=n,uuid=str(uuid.uuid5(uuid.NAMESPACE_URL,n)),**{'from':[rect[0],20.46,-4.8],'to':[rect[1],20.54,8.8]})
 e['faces']={key:{'uv':[28,2,30,4],'texture':0} for key in e['faces']}
 m['elements'].append(e);chamber['children'].append(e['uuid'])

# Map physical models to material tiles. Rails use copper, lower chassis rough deepslate.
def tile_for(n,face):
 if n in base: return (8,8) if face=='up' else (0,8)
 if n=='machined door rails':return (8,0)
 if n in {'lower bulkhead','upper bulkhead','corner brackets'}:
  return (8,0)
 if n in {'cross bar','door latch'}:return (0,16)
 if n.startswith('door face ') or n.startswith('door upright ') or n=='outer chamber shell':
  return (0,0) if face in ('north','up','east','west') else (0,8)
 if n in {'terminal deck','sample tray','plinth trim'}:
  return (8,0) if face=='north' else (8,8)
 if n in {'pull handle','bezel'}:return (0,16)
 if n in {'drawer housing','equipment dolly','terminal pedestal','CRT body','CRT back','rack upright A','rack upright B'}:
  return (0,0) if face in ('north','up') else (8,8)
 return None

def intervals(a,b):
 return [(a+i*(b-a)/math.ceil((b-a)/8),a+(i+1)*(b-a)/math.ceil((b-a)/8))
         for i in range(math.ceil((b-a)/8))]
dim={'north':(0,1,2,0),'south':(0,1,2,1),'east':(2,1,0,1),'west':(2,1,0,0),'up':(0,2,1,1),'down':(0,2,1,0)}
out={}
for e in m['elements']:
 n=e['name']
 if not any(tile_for(n,d) for d in dim):
  out[e['uuid']]=[e];continue
 f,t=e['from'],e['to']; res=[]
 for ix,xyz in enumerate(product(*(intervals(a,b) for a,b in zip(f,t)))):
  q={**e,'uuid':e['uuid'] if ix==0 else str(uuid.uuid5(uuid.UUID(e['uuid']),str(ix))), 'from':[a for a,b in xyz],'to':[b for a,b in xyz]}
  q['faces']={}
  for d,(u,v,z,sgn) in dim.items():
   if abs(xyz[z][sgn]-(t if sgn else f)[z])>1e-6:
    q['faces'][d]={'texture':None,'uv':[0,0,0,0]};continue
   face=e['faces'][d]
   tile=tile_for(n,d)
   if not tile or face.get('texture') is None:q['faces'][d]=face;continue
   u1,v1=tile
   a,b=xyz[u][1]-xyz[u][0],xyz[v][1]-xyz[v][0]
   # 1 atlas pixel per model unit; trim subpixel edges rather than magnifying a full tile.
   q['faces'][d]={'texture':0,'uv':[u1,v1,u1+a,v1+b]}
  res.append(q)
 out[e['uuid']]=res
m['elements']=[e for cs in out.values() for e in cs]
for group in m['outliner']:
 group['children']=[e['uuid'] for uid in group['children'] for e in out[uid]]
png=io.BytesIO();im.save(png,format='PNG')
m['textures'][0]['source']='data:image/png;base64,'+base64.b64encode(png.getvalue()).decode()
m['textures'][0]['name']='gene_modifier_lab_32.png'
m['name']='Gene Modifier - Lab'
assert len(m['elements'])==len(set(e['uuid'] for e in m['elements']))
dst.write_text(json.dumps(m,separators=(',',':')))
