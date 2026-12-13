from pathlib import Path
import base64, uuid, json, io, math
from itertools import product
from PIL import Image

root=Path(__file__).resolve().parents[1]
src=root/'art/genetics/Gene-Modifier-Plain-Glass.bbmodel'
dst=src.with_name('Gene-Modifier-Deepslate.bbmodel')
m=json.loads(src.read_text())
im=Image.open(io.BytesIO(base64.b64decode(m['textures'][0]['source'].split(',')[1]))).convert('RGBA')
def draw(tile, x,y, pal):
    for j,row in enumerate(tile.split()):
        for i,c in enumerate(row):
            im.putpixel((x+i,y+j),tuple(bytes.fromhex(pal[int(c)]))+(255,))

# Large clusters and veins, not per-pixel noise. Every cell is a crisp model pixel.
draw('01211221 12221111 22333210 23322201 22111112 11122122 01222322 12211112',0,0,['38383c','4b494d','57555a','656168'])
draw('01122443 12223332 22333123 23221233 32221334 22122332 11333221 04432210',8,0,['634534','805138','995f41','b47550','c78a66'])
draw('11221101 22332211 23111223 11122333 02233112 12321112 23212322 11123211',0,8,['2c2b2f','38373b','454448','525055'])
draw('01122120 11232321 12222221 23322220 32223222 11222331 12221221 02211110',8,8,['414046','59575c','69666a','767276'])
draw('01222110 12232121 22211223 12322322 11233211 02211122 12322231 21123210',0,16,['222329','2d2e34','373841','41424a'])
draw('01111110 12333321 12444421 12344321 12444421 12333321 12222221 01111110',8,16,['332b29','735241','a36a4d','7c503d','412e27'])
for y in range(26,32):
 for x in range(6): im.putpixel((x,y),(72,143,156,72))
# Bright lights and dark glass outside these free atlas tiles are unchanged.
base={'rear platform','chamber plinth','sample platform','platform bridge','computer platform'}
for e in m['elements']:
 n=e['name']; f,t=e['from'],e['to']
 if n in base:
  t[1]=max(1.75,t[1])
 if n=='grille slot':
  f[1],t[1]=1.75,1.875
 if n=='CRT body': t[2]=3.99
 if n=='CRT back':
  f[0],f[2],t[0]= -17.5,3.99,-9.5
  f[1],t[1]=7+3,13.5+3
 if n=='bezel':
  f[2]=-1.3
 if n=='machined door rails':
  f[1] -= .035
  t[1] += .13
  if f[0]<0: f[0]-=.15
  else: t[0]+=.15
 if n=='Tinted glass':
  e['faces']['up']['uv']=[0.25,26.25,5.75,31.75]

# Map physical models to material tiles. Rails use copper, lower chassis rough deepslate.
def tile_for(n,face):
 if n in base: return (0,0) if face=='up' else (0,8)
 if n=='machined door rails':return (8,0)
 if n in {'cross bar','lower bulkhead','upper bulkhead','corner brackets','door latch'}:
  return (8,0)
 if n.startswith('door face ') or n.startswith('door upright ') or n=='outer chamber shell':
  return (0,0) if face in ('north','up','east','west') else (0,8)
 if n in {'terminal deck','sample tray','pull handle','plinth trim'}:
  return (8,0) if face=='north' else (8,8)
 if n in {'drawer housing','equipment dolly','terminal pedestal','CRT body','CRT back','bezel','rack upright A','rack upright B'}:
  return (8,8) if face in ('north','up') else (0,16)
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
m['textures'][0]['name']='gene_modifier_deepslate_32.png'
m['name']='Gene Modifier - Deepslate'
assert len(m['elements'])==len(set(e['uuid'] for e in m['elements']))
dst.write_text(json.dumps(m,separators=(',',':')))
