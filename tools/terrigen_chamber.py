"""Generate one chamber mesh for the editor and the Forge multiblock (Pillow)."""
import json
import math
from pathlib import Path
from PIL import Image, ImageColor

root = Path('src/main/resources/assets/xgeneration')
art = Path('art/structures/terrigen-chamber')
art.mkdir(parents=True,exist_ok=True)
Path('build').mkdir(exist_ok=True)
atlas = Image.new('RGBA',(128,128))
# A shared material atlas keeps the pixels aligned across the model seams.
colors = {
    'pearl':'e0e1d9','alloy':'aab1b1','shade':'697982','edge':'38404d',
    'rubber':'242132','hot':'ff80c9','wine':'86235e','white':'fff9e5',
    'steel':'90989d','black':'171925','pink':'d33789','violet':'491d47'
}
uv={}
for i,(name,color) in enumerate(colors.items()):
    x,y=(i%8)*16,(i//8)*16
    atlas.paste(ImageColor.getrgb('#'+color)+(255,),(x,y,x+16,y+16))
    uv[name]=[x,y,x+16,y+16]

def tile(name,x0,y0,w,h,fn):
    for y in range(h):
        for x in range(w):
            atlas.putpixel((x0+x,y0+y),ImageColor.getrgb('#'+fn(x,y))+(255,))
    uv[name]=[x0,y0,x0+w,y0+h]

def metal(x,y):
    ramp=['53626e','798991','9aa6aa','bbc4c6','d0d6d3','eef0e8','fffef0','e5e7dd',
          'd8dad2','c8cfc9','c0c7c4','b8bfbd','afb8b7','969fa2','828f97','525d6a']
    if y in (0,31):return '646d76'
    if y in (3,28) and x in (2,13):return '616976'
    return ramp[x]

def plasma(x,y):
    # Curved filaments on the inner lining, visible even before a player enters.
    f=math.sin(x*.41+y*.16+1.7*math.sin(y*.29))+.42*math.cos(x*.73-y*.17)
    idx=max(0,min(6,round(2.9+f*1.8+math.sin(y*.08))))
    return ['57153c','852057','af216a','cb307f','df438d','ee5da2','ff98c6'][idx]

tile('brushed',0,32,16,32,metal)
tile('mist',16,32,32,48,plasma)
tile('flute',48,32,16,32,lambda x,y:['242533','434555','606572','313445'][x%4])
tile('rim',64,32,16,16,lambda x,y:['5d6573','c1c6be','e4e7da','f5f6ee','dcdfd7','c2c7c0','a7afad','818e94'][y//2])
runes=['100101111','111010010','101010101','011010110','110100011','001111100','101111001']
def glyph(x,y):
    if y in (0,7):return '49233f'
    if y==1:return 'fa80b3'
    if y==6:return '962560'
    if 0<x%5<4 and 2<=y<=4 and runes[x//5%7][(y-2)*3+x%5-1]=='1':return 'a31c65'
    return 'e6d9cd'
tile('script',0,88,60,8,glyph)
atlas.save(root/'textures/block/terrigen_shell.png')
atlas.save(art/'TerrigenChamber.png')
mesh=[]
def cube(label,x,y,z,w,h,d,material,angle=0):
    mesh.append(dict(name=label+'_'+str(len(mesh)),origin=[x,y,z],rotation=[0,0,angle],
        **{'from':[x-w/2,y-h/2,z-d/2],'to':[x+w/2,y+h/2,z+d/2]},
        faces={face:uv[material] for face in ['north','south','east','west','up','down']}))

# Front is north. Each rim approximates an oval in horizontal cross section.
def rim(label,y,h,r,mat):
    cube(label,0,y,0,2*r,h,16,mat)
    for sign in (-1,1):
        for width,start,end in [(2*r-4,8,11.5),(2*r-9,11.5,14),(15,14,r)]:
            if end>start:
                cube(label,0,y,sign*(start+end)/2,width,h,end-start,mat)

rim('foot',.92,1.8,17,'edge')
rim('plinth',2.45,1.35,16.55,'rim')
rim('crown',48.9,2,16.9,'shade')
rim('seal',50.55,1.3,16.15,'wine')
rim('top',52.1,2,16.8,'rim')
rim('lid',53.55,1,14,'alloy')
cube('ceiling_light',0,47.65,0,15,.55,15,'hot')
cube('platform',0,3.21,0,15,.44,15,'violet')
cube('heart',0,3.46,0,11,.15,11,'pink',0)
# The platform is only included in the editor. In Forge the core top is flush with the floor.
for s in (-1,1):
    cube('rear_post',s*10.65,25,11.5,5.5,46,4,'brushed')
    cube('outer_post',s*13.82,25,8.66,3.7,46,4,'shade')
    cube('liner',s*14,25,0,1,46,15,'mist')
    cube('rail',s*15.03,25,0,1.2,46,15.7,'brushed')
    cube('vent',s*15.8,25,0,.6,32,8,'flute')
    cube('silver_spine',s*16.26,25,0,.48,29,1,'pearl')
    cube('gasket',s*10.1,25,-11.57,2,46,4.1,'rubber')
    cube('jamb',s*11.77,25,-11.3,3.45,46,5.2,'brushed')
    cube('bevel',s*14,25,-8.52,2.34,46,3.8,'alloy')
    cube('lit_seam',s*9.63,25,-13.66,.59,41,.38,'hot')
    cube('trim',s*10.48,25,-14.05,.46,43,.4,'white')
    cube('bridge',s*13.23,24,-12.9,4,6,3.5,'shade')
    cube('socket',s*16.85,24,-7,3.3,5,5,'rubber')
    for index,(w,h,z,mat) in enumerate([(6,9,-14.2,'edge'),(8,6,-14.3,'edge'),
            (5,7,-14.92,'alloy'),(6,5,-15,'steel'),(4,4,-15.64,'rubber'),(2.7,2.7,-16.08,'hot')]):
        cube('hinge',s*13.4,24,z,w,h,.7,mat)
    for y in (6,43):
        cube('fastener',s*12.1,y,-14.23,1.1,1.1,.51,'edge')
    # Angled guards end at the V in front of the lower lip.
    cube('apron',s*7.2,3.5,-12.9,7,4.6,3.36,'alloy')
    cube('lip_shadow',s*5.56,4.93,-14.15,12.12,3.9,2,'edge',s*22.5)
    cube('lip',s*5.56,4.53,-14.77,12.12,3.55,1.86,'rim',s*22.5)
    cube('arch',s*5.35,45.44,-13.6,12.1,3.4,2.72,'edge',-s*22.5)
    cube('hood',s*5.35,46.3,-14.41,12.1,3.13,2,'rim',-s*22.5)
cube('back',0,25.1,13.68,16,46,2.5,'brushed')
cube('vapor',0,25.1,12.23,16.1,45,.51,'mist')
cube('rear_inset',0,25,15.1,9,40,.65,'flute')
cube('energy_bus',0,25,15.58,1.5,37,.42,'pink')
for y in (7,24,41):
    cube('rear_link',0,y,15.96,6,2,.5,'alloy')
cube('inscribed_band',0,47.15,-15.89,26,3.6,1.04,'script',22.5)
cube('overlap',4.36,49.23,-16.69,18.4,3.22,1.04,'rim',-22.5)
cube('crest',0,47.48,-17.37,3.21,3.21,.6,'edge',45)
cube('jewel',0,47.48,-17.76,2.08,2.08,.36,'hot',45)
Path('build/chamber.json').write_text(json.dumps(mesh))

# Ring numbered clockwise starting at the threshold. Its empty middle slot (8)
# holds the lid instead. Segment models rotate as a unit with the template.
ring=[(0,-1),(1,-1),(1,0),(1,1),(0,1),(-1,1),(-1,0),(-1,-1)]
models=[[] for _ in range(24)]
def emit(part,lo,hi,source,texture):
    x,z=ring[part%8] if part!=8 else (0,0)
    shift=[8-16*x,-16*(part//8 if part!=8 else 3),8-16*z]
    def local(p):
        result=[round(a+b,5) for a,b in zip(p,shift)]
        assert all(-16<=a<=32 for a in result),(part,source['name'],result)
        return result
    item={'from':local(lo),'to':local(hi),'faces':{
        f:{'texture':'#shell','uv':[round(t/8,6) for t in texture]} for f in source['faces']}}
    if source['rotation'][2]:
        item['rotation']=dict(origin=local(source['origin']),axis='z',angle=source['rotation'][2])
    models[part].append(item)

for box in mesh:
    label=box['name'].rsplit('_',1)[0]
    lo,hi=box['from'],box['to']
    x,y,z=box['origin']
    tex=box['faces']['north']
    if label in ('platform','heart'):continue
    if label in ('foot','plinth','crown','seal','top','lid','ceiling_light'):
        # Slice wide horizontal rings at the block boundaries. Keep the footwell clear.
        for dx,dz in ring+[(0,0)]:
            a=[max(dx*16-8,lo[0]),lo[1],max(dz*16-8,lo[2])]
            b=[min(dx*16+8,hi[0]),hi[1],min(dz*16+8,hi[2])]
            if any(i>=j for i,j in zip(a,b)):continue
            if dx==dz==0:
                if y>40:emit(8,a,b,box,tex)
            else:emit((16 if y>40 else 0)+ring.index((dx,dz)),a,b,box,tex)
        continue
    if box['rotation'][2]:
        emit(0 if y<10 else 16,lo,hi,box,tex)
        continue
    dx,dz=[0 if abs(t)<8 else (1 if t>0 else -1) for t in (x,z)]
    part=ring.index((dx,dz))
    for j in range(3):
        a,b=max(j*16,lo[1]),min(16*(j+1) if j<2 else 64,hi[1])
        if b<=a:continue
        u,v,U,V=tex
        remap=lambda t:v+(V-v)*(hi[1]-t)/(hi[1]-lo[1])
        emit(part+j*8,[lo[0],a,lo[2]],[hi[0],b,hi[2]],box,[u,remap(b),U,remap(a)])

def write(file,obj):
    file.parent.mkdir(parents=True,exist_ok=True)
    file.write_bytes((json.dumps(obj,separators=(',',':'))+'\n').encode())
variants={}
for i,items in enumerate(models):
    assert items,i
    texture='xgeneration:block/terrigen_shell'
    write(root/f'models/block/chamber/{i}.json',dict(textures=dict(shell=texture,particle=texture),elements=items))
    for k,facing in enumerate(['north','east','south','west']):
        variants[f'facing={facing},part={i}']=dict(model=f'xgeneration:block/chamber/{i}',y=k*90)
write(root/'blockstates/terrigen_shell.json',dict(variants=variants))
