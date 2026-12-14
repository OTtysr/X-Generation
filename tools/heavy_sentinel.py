"""Generate the shared Forge/Blockbench sentinel rig. Run from repository root with Pillow."""
import json
from math import radians, ceil
from pathlib import Path
from PIL import Image

Path('build').mkdir(exist_ok=True)
assets = Path('src/main/resources/assets/xgeneration')
atlas = Image.new('RGBA', (256,256))
glow = Image.new('RGBA', atlas.size)
ramps = {
 'steel':'0b1021 141d34 222f50 354a71 526d95 819ec1 c3dfec',
 'blue':'11112b 1b2146 283962 3b5586 5679ab 89b1d9 d0eafa',
 'plum':'180e29 2e1a48 4c3066 674580 8e64a6 bf91d4 e5c9eb',
 'black':'080b11 0e141d 18202a 29353d 45525a 697984 97a8b1',
 'silver':'202233 3d4258 666a7a 9295a0 c5c6c9 e8e6dc fffff4',
 'lens':'3c1222 702028 c3431d e87b15 ffb92d ffe978 fffada',
 'bronze':'201923 413237 68504a 987765 c29e7c e2c19d ffe4bf',
 'helm':'1b1124 331d37 502847 713d5c 945674 c4849f efbbcf',
 'eye':'062922 09472a 00a550 00dc66 31ff87 a5ffcf ffffff'
}
def color(key):
    return tuple(bytes.fromhex(key))+(255,)

parts = []
pending = []
def bone(name, x,y,z, parent=None, rot=(0,0,0)):
    px,py,pz = parent[1] if parent else (0,24,0)
    data = dict(name=name, pivot=[round(x-px,4),round(py-y,4),round(z-pz,4),
                *[round(radians(r),6) for r in rot]], cubes=[], children=[])
    (parent[0]['children'] if parent else parts).append(data)
    return data,(x,y,z)

def box(b, mat, x,y,z, w,h,d):
    # Physical size is independent of the integer UV footprint in SuitRig.
    px,py,pz = b[1]
    W,H,D = (max(1,ceil(v*.88)) for v in (w,h,d))
    if mat == 'lens':
        W,H = round(2*w),round(2*h)
    if mat in ('helm','bronze','eye') and d<6:
        W,H,D = [ceil(n*1.5) for n in (w,h,d)]
    key = (mat,W,H,D)
    c = [0,0,x-px-W/2,py-y-H/2,z-pz-D/2,W,H,D,(w-W)/2,(h-H)/2,(d-D)/2]
    c = [round(i,4) for i in c]
    b[0]['cubes'].append(c)
    pending.append((key,c))

root=bone('root',0,47,0)
body=bone('torso',0,49,0,root)
head=bone('head',0,85,0,body)
box(body,'black',0,84,0,10,7,9)
# Domed shell and a recessed face. 85..100.5 in design coordinates.
box(head,'helm',0,92.7,.45,10.8,11.2,10.5)
box(head,'helm',0,97.5,.28,10.4,2.6,10.4)
box(head,'helm',0,99,.25,8.8,1.6,8.95)
box(head,'helm',0,100,.2,6.2,1,6.6)
box(head,'black',0,91.4,-4.85,10,7.5,1.6)
box(head,'bronze',0,89.5,-5.34,8.7,4.9,1.46)
box(head,'bronze',0,87.6,-5.5,6.6,2.75,1.7)
box(head,'helm',0,85.92,-3.2,6.9,1.55,6.6)
box(head,'helm',0,95.48,-5.28,10.85,3.55,1.52)
for x in range(-2,3):
    box(head,'helm',x*2.12,95.3+.21*abs(x),-6.13+.08*abs(x),1.82,3.68,1.32)
box(head,'bronze',0,92,-6,1.8,3.85,1.72)
box(head,'bronze',0,90.55,-6.7,1.38,1.16,1.24)
box(head,'black',0,87.98,-6.49,4.35,1.09,.55)
for x in range(-2,3):
    box(head,'steel',x*.71,88,-6.8,.39,.62,.17)
box(head,'bronze',0,86.95,-6.37,4.6,.77,.68)

# Continuous armored barrel around the central drive.
box(body,'black',0,61,0,21,21,14)
for i in range(3):
    box(body,'steel',0,55.5+4.25*i,0,21.8+i,3.96,15.1+i*.45)
box(body,'steel',0,74,0,29,14,17)
box(body,'blue',0,81,0,23,6,15)
box(body,'blue',0,75,-8.4,25,13,4)
box(body,'steel',0,67.5,0,26,3.4,16.3)
box(body,'steel',0,67.6,-8.75,18,2.8,2.1)
box(body,'steel',0,82.3,-7,16,2.25,4.5)
box(body,'black',0,84,0,15,1.8,13)
box(body,'black',0,78,0,40,6,7)
box(body,'steel',0,74,8,18,15,4)
for x in (-6,6):
    box(body,'steel',x,58,6.2,3,13,3)
    box(body,'black',x,59,7.7,1.3,9,.5)
for i in range(5):
    box(body,'black',0,69+i*2.1,10.05,13,1.25,.7)
box(root,'black',0,48,0,25,9,14)
box(root,'steel',0,50,0,26,5.2,16)
box(root,'blue',0,50,-8,9,4.4,2.6)
box(root,'black',0,50,-9.35,7,2.4,.6)
box(root,'steel',0,45,-5,10,6,6)
box(root,'blue',0,42.4,-4,6,2,5)
for s,n in [(-1,'right'),(1,'left')]:
    def panel(parent,label,x,y,z,angle,mat,w,h,d):
        p=bone(n+'_'+label,s*x,y,z,parent,(0,0,s*angle))
        box(p,mat,s*x,y,z,w,h,d)
        return p
    box(head,'helm',s*5.27,93.4,-.52,1.17,8.3,7.4)
    box(head,'black',s*5.72,92,-.84,.8,4.7,4.18)
    box(head,'helm',s*6.14,92,-.84,.47,3.27,3.3)
    panel(head,'dome',4.03,98.14,.1,45,'helm',1.7,2.56,8.2)
    panel(head,'optic',2.52,92.66,-5.9,-13,'eye',1.68,1.06,.61)
    panel(head,'cheek',3.43,90.75,-5.8,-26,'bronze',2.8,1.94,.86)
    panel(head,'jaw',4.33,88.5,-3.95,20,'helm',1.23,5.92,4.9)
    panel(head,'brow',2.72,93.66,-6.11,-13,'black',3.83,.49,.53)
    panel(body,'collar',11,81,-1,24,'blue',7,4.8,15.6)
    panel(body,'wing',13.6,74,-6.2,-9,'blue',4.5,12.5,6.6)
    panel(body,'seam',10.8,75,-10.39,-12,'steel',.7,11,.38)
    panel(body,'lower',10.6,68,-7.9,-22,'steel',6.4,3.2,4)
    box(body,'black',s*10.5,58,-7.74,1.45,11,.95)
    box(body,'silver',s*10.5,58,-8.2,.55,9,.42)
    panel(root,'hip',10,46,-4,-21,'steel',7.5,4.8,8.8)
    arm=bone(n+'_arm',s*20,78,0,body)
    box(arm,'black',s*20,76,0,10,10,12)
    box(arm,'blue',s*21,76,0,11.2,10,14)
    box(arm,'steel',s*20.5,81,0,8.8,3.6,11.8)
    panel(arm,'cap',25.3,79,0,33,'blue',4.3,6.6,12.4)
    box(arm,'steel',s*26.3,75,0,2.8,7,10)
    box(arm,'black',s*27.7,76,0,.6,4.6,4.6)
    box(arm,'silver',s*28,76,0,.6,2.7,2.7)
    box(arm,'black',s*20,66,0,8,15,9)
    panel(arm,'sleeve',21,66,0,6,'plum',9,9.6,11.5)
    panel(arm,'cuff',21.5,63.2,-5.65,24,'plum',7.7,2.8,1.55)
    box(arm,'silver',s*17.4,61,-4.4,1.2,4.7,1.3)
    fore=bone(n+'_elbow',s*20,59,0,arm)
    box(fore,'black',s*20,59,0,9,6.8,9)
    box(fore,'steel',s*20,58,-4.4,6,5,2)
    box(fore,'silver',s*20,58,-5.5,3,3,.8)
    box(fore,'steel',s*21,50,0,10,12,11)
    box(fore,'blue',s*21,54,0,11.6,4,12.7)
    box(fore,'blue',s*21,50,-5.6,7.5,9,2)
    box(fore,'black',s*21,44,0,8,4,9)
    box(fore,'steel',s*21,44,0,9,1.5,10)
    hand=bone(n+'_wrist',s*21,44,0,fore)
    box(hand,'steel',s*21,41,-1,8,5,9)
    for i in range(4):
        box(hand,'blue',s*22.4,37,-4.1+i*2.12,3,5,1.78)
        box(hand,'steel',s*21.6,34,-4.1+i*2.12,3.5,2,1.8)
    panel(hand,'thumb',18,38,-4,18,'blue',3,4.5,3.5)
    leg=bone(n+'_thigh',s*9,46,0,root)
    box(leg,'black',s*8.5,37,0,11.5,18,12)
    box(leg,'plum',s*9,37,0,12.6,15,14)
    panel(leg,'thigh_shell',9,37,-6.65,5,'plum',9.4,14,2.5)
    panel(leg,'thigh_edge',14.6,37,0,5,'plum',3.7,12,10)
    box(leg,'steel',s*9,29,0,10.6,3,11.5)
    shin=bone(n+'_knee',s*10,24,0,leg)
    box(shin,'black',s*10,24,0,11,8,11)
    box(shin,'steel',s*10,24,-5.4,8,7.5,4)
    box(shin,'blue',s*10,24,-7.55,6,6,1.45)
    box(shin,'steel',s*15.5,24,0,1.4,5.2,5.2)
    box(shin,'black',s*16.15,24,0,.66,3.4,3.4)
    box(shin,'steel',s*10,14,0,11.7,14,12)
    box(shin,'blue',s*10,14,-6,8,13,2.5)
    box(shin,'steel',s*10,19,0,13,4,14)
    box(shin,'steel',s*10,8,0,12.5,3,13)
    foot=bone(n+'_ankle',s*10,6,0,shin)
    box(foot,'black',s*10,1,-2.5,14.2,2,20.4)
    box(foot,'blue',s*10,3.4,-2.5,14,3,20)
    box(foot,'steel',s*10,5.4,-.6,12.8,3,14)
    box(foot,'blue',s*10,5,-8,11,2,6)

# All concentric layers share the torso's sagittal plane.
for mat,size,z in [('black',11,-10.54),('silver',10,-11),('lens',8,-11.55)]:
    for i,ratio in enumerate((.4,.68,.84,.94,1)):
        box(body,mat,0,74.5,z-i*.03,size*ratio,size*(1,.94,.84,.68,.4)[i],.85)
# Uniform conversion keeps the crown at 6 blocks and the sole on the ground.
unit = 96 / 100.5
def to_game(part):
    pivot = part['pivot']
    for axis in range(3):
        base = 24 if part['name']=='root' and axis==1 else 0
        pivot[axis] = round(base+(pivot[axis]-base)*unit,5)
    for c in part['cubes']:
        for i in range(3):
            half=c[5+i]/2
            for k in (2+i,8+i):
                c[k]=round((c[k]+half)*unit-half,5)
    for child in part['children']:
        to_game(child)
to_game(parts[0])

u=v=row=0
windows={}
for key in sorted({k for k,c in pending},key=lambda k:(-k[2]-k[3],k)):
    mat,w,h,d=key
    if u+2*(w+d)>256:
        u,v,row=0,v+row,0
    assert v+h+d<=256
    windows[key]=(u,v)
    for x,y,W,H,shade in [(d,0,w,d,1),(d+w,0,w,d,-2),(0,d,d,h,-1),
                          (d,d,w,h,0),(d+w,d,d,h,-1),(2*d+w,d,w,h,0)]:
        for j in range(H):
            for i in range(W):
                level=3+shade+(j<H*.26)-(j>H*.66)
                if W>=3 and H>=3:
                    if i==0: level+=1
                    if i==W-1: level-=1
                    if j==0: level+=1
                    if j==H-1: level-=2
                    if mat not in ("helm","bronze") and W>5 and H>5 and i in (1,W-2) and j in (1,H-2):level=1
                    if mat not in ("helm","bronze") and W>6 and i+j in (4,5):level+=1
                pos=(u+x+i,v+y+j)
                if mat in ('lens','eye'):
                    r=((i-(W-1)/2)**2+(j-(H-1)/2)**2)**.5
                    glow.putpixel(pos,color(ramps[mat].split()[max(3,6-int(r*.44)) if mat=='lens' else (6 if r<.6 else 4)]))
                    level=1
                atlas.putpixel(pos,color(ramps[mat].split()[max(0,min(6,level))]))
    u+=2*(w+d)
    row=max(row,h+d)
for k,c in pending:c[:2]=windows[k]
print(len(pending),'boxes, atlas rows',v+row)
atlas.save(assets/'textures/entity/heavy_sentinel.png')
glow.save(assets/'textures/entity/heavy_sentinel_glow.png')
def save(name,data):
    (assets/'rig'/('heavy_sentinel'+name+'.json')).write_bytes((json.dumps(data,indent=2)+'\n').encode())
save('',dict(texture_size=256,parts=parts))

# Keyframes in server ticks, local degrees. Positive lift raises the pelvis.
motion={}
def clip(name,length,**tracks):
    result={}
    for key,values in tracks.items():
        result[key]=[[round(i*length/(len(values)-1),3),*(list(v) if isinstance(v,tuple) else [v,0,0])]
                     for i,v in enumerate(values)]
    for key in result.get('lift',[]):
        key[1]=round(key[1]*unit,5)
    motion[name]=dict(duration=length,tracks=result)
clip('idle',88,head=[(2,-9,0),(0,0,0),(3,11,0),(1,0,0),(2,-9,0)],
     torso=[0,1.6,0],right_elbow=[-8,-11,-8],left_elbow=[-8,-11,-8])
clip('wake',32,head=[32,32,12,-6,0],torso=[14,12,0,-3,0],
     left_elbow=[-22,-28,-8],right_elbow=[-22,-28,-8])
clip('walk',28,lift=[-1,0,-1,0,-1],torso=[(3,6,2),(4,0,0),(3,-6,-2),(4,0,0),(3,6,2)],
     right_thigh=[-16,-2,13,-23,-16],left_thigh=[13,-23,-16,-2,13],
     right_knee=[4,3,2,39,4],left_knee=[2,39,4,3,2],
     right_ankle=[12,-1,-15,-16,12],left_ankle=[-15,-16,12,-1,-15],
     right_arm=[16,0,-16,0,16],left_arm=[-16,0,16,0,-16],
     right_elbow=[-6,-10,-18,-10,-6],left_elbow=[-18,-10,-6,-10,-18])
clip('strike',18,torso=[0,(-9,14,0),(30,-18,0),(18,-10,0),0],
     right_arm=[0,(-95,0,18),(-58,-18,-18),(-42,-12,-8),0],
     right_elbow=[-8,-74,-5,-18,-8],left_arm=[0,15,0],head=[0,-15,0])
clip('hurt',10,torso=[0,(-10,7,0),-5,0],head=[0,-15,0],left_arm=[0,-24,0])
clip('death',20,lift=[0,-.18,-.7,-1.8,-3.84,-6.51,-9.69,-13.11,-15.3,-15.3,-15.3],torso=[0,3,17,31,47],
     right_thigh=[0,-9,-8,0,0],right_knee=[0,34,68,90,90],right_ankle=[0,-25,-60,-90,-90],
     left_thigh=[0,-18,-45,-72,-74],left_knee=[0,20,50,76,76],left_ankle=[0,-2,-5,-4,-2],
     left_arm=[0,-12,-22,-33,-41],right_arm=[0,-8,-18,-30,-46],head=[0,15,31])
save('_motion',motion)
Image.alpha_composite(atlas,glow).save('build/sentinel-lit.png')
