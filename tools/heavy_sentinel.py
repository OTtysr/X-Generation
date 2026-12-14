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
 'eye':'460916 870e28 dc122b ff2934 ff1a27 ff5254 ffffff'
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
    W,H,D = (max(1,ceil(v)) for v in (w,h,d))
    key = (mat,W,H,D)
    c = [0,0,x-px-W/2,py-y-H/2,z-pz-D/2,W,H,D,(w-W)/2,(h-H)/2,(d-D)/2]
    c = [round(i,4) for i in c]
    b[0]['cubes'].append(c)
    pending.append((key,c))

root=bone('root',0,47,0)
body=bone('torso',0,49,0,root)
head=bone('head',0,85,0,body)
box(body,'black',0,84,0,10,7,9)
box(head,'steel',0,90,0,12,10,11)
box(head,'plum',0,94,0,13,3,11.6)
box(head,'plum',0,95.6,0,10,1,9)
box(head,'silver',0,89.7,-5.55,10.4,6,1.1)
box(head,'black',0,91,-6.2,10,1.9,.45)
box(head,'silver',0,90,-6.75,1.55,3.2,1.2)
box(head,'black',0,88.2,-6.31,5,1.35,.56)
box(head,'plum',0,86.4,-5.4,6,2.25,2.6)
for i in range(-2,3):
    box(head,'silver',i*.89,88.2,-6.65,.52,.7,.25)

box(body,'black',0,68,0,18,29,11.6)
box(body,'steel',0,76,0,29,13,15)
box(body,'blue',0,82,0,24,5,14)
box(body,'blue',0,77,-7.5,12,10,4)
box(body,'steel',0,70,-7.2,13,4,2)
box(body,'steel',0,74,8,18,15,4)
for x in (-6,6):
    box(body,'steel',x,58,6.2,3,13,3)
    box(body,'black',x,59,7.7,1.3,9,.5)
for i in range(5):
    box(body,'black',0,69+i*2.1,10.05,13,1.25,.7)
for i in range(4):
    for s in (-1,1):
        box(body,'blue',s*(3.2-.33*i),67-i*3.7,-6.95,6-.66*i,3.45,2.15)
box(root,'black',0,48,0,18,10,11)
box(root,'steel',0,49,-5.7,8,6,4)
box(root,'blue',0,48.5,-8,5,3,1)
for s,n in [(-1,'right'),(1,'left')]:
    def panel(parent,label,x,y,z,angle,mat,w,h,d):
        p=bone(n+'_'+label,s*x,y,z,parent,(0,0,s*angle))
        box(p,mat,s*x,y,z,w,h,d)
        return p
    box(head,'plum',s*5.8,90,0,1.9,7.7,10)
    box(head,'plum',s*3.4,94,-5.95,.58,2.85,.55)
    panel(head,'optic',2.85,91,-6.62,-10,'eye',3.1,1.42,.59)
    panel(head,'brow',3.2,92.3,-6.48,-10,'plum',5.95,1.1,1)
    panel(head,'jaw',4.25,88.4,-6.39,-35,'silver',2.2,4.4,1)
    panel(body,'breast',10,76,-6.9,-12,'blue',12,11,5)
    panel(body,'collar',9,81.1,-6.8,10,'blue',12.4,3,3.3)
    panel(body,'rib',12,68,0,17,'steel',5,11,12)
    panel(body,'piston',9,60,-4,18,'black',2.5,15,3)
    panel(body,'strut',8,59,-6.1,18,'silver',1.25,10,2.2)
    panel(root,'hip',8,50,0,-16,'steel',10,5,13)
    arm=bone(n+'_arm',s*19,78,0,body)
    box(arm,'black',s*19,73,0,8.6,15,9.4)
    panel(arm,'pauldron',21.5,76,0,16,'blue',10.5,12,16)
    panel(arm,'rim',22,71.25,0,16,'steel',11,2,16.5)
    panel(arm,'cap',21,82,0,16,'blue',8,2.5,13)
    panel(arm,'bicep',20,65,0,6,'plum',9,10,10)
    box(arm,'plum',s*20,65,-5.1,5.8,7,2.2)
    fore=bone(n+'_elbow',s*20,59,0,arm)
    box(fore,'black',s*20,59,0,8,6.5,8)
    box(fore,'steel',s*21,51,-.6,11,12,12)
    panel(fore,'gauntlet',22,52,-6.6,12,'blue',8.7,10,3)
    box(fore,'blue',s*21,56,-1,11.8,3,12.8)
    box(fore,'black',s*21,44,0,7,4,8)
    hand=bone(n+'_wrist',s*21,44,0,fore)
    box(hand,'steel',s*21,41,-1,8,5,9)
    for i in range(4):
        box(hand,'blue',s*21.7,38,-4.1+i*2.12,6,3.8,1.93)
        box(hand,'steel',s*19,37,-4.1+i*2.12,2.5,2.8,1.88)
    panel(hand,'thumb',17.75,40,-4,22,'blue',3,4.5,3.5)
    leg=bone(n+'_thigh',s*9,46,0,root)
    box(leg,'black',s*9,39,0,10,16,10)
    panel(leg,'outer',12.25,36,0,7,'plum',7.5,18,14)
    panel(leg,'quad',9.4,35.5,-5.9,5,'plum',10,15.8,4)
    panel(leg,'ridge',12,36,-8,5,'plum',1.25,14,.95)
    shin=bone(n+'_knee',s*10,24,0,leg)
    box(shin,'black',s*10,24,0,10.6,8,10)
    box(shin,'steel',s*10,24,-5.2,9,7,5)
    box(shin,'blue',s*10,24,-7.8,7,4.5,1.8)
    box(shin,'steel',s*10,14,0,11,14,11)
    box(shin,'blue',s*10,14,-5.6,8,13,3)
    box(shin,'steel',s*10,8,0,13,3,13)
    foot=bone(n+'_ankle',s*10,6,0,shin)
    box(foot,'black',s*10,1,-2.5,14.2,2,20.4)
    box(foot,'blue',s*10,3.4,-2.5,14,3,20)
    box(foot,'steel',s*10,5.4,-.6,12.8,3,14)
    box(foot,'blue',s*10,5,-8,11,2,6)

# Stepped circular reactor, offset to the sentinel's left chest.
for mat,size,z in [('black',9,-9.5),('silver',8,-10.1),('lens',6.8,-10.6),('lens',4.3,-10.82)]:
    box(body,mat,6.4,77.7,z,size,size*.62,1)
    box(body,mat,6.4,77.7,z-.04,size*.62,size,1)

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
                    if W>5 and H>5 and i in (1,W-2) and j in (1,H-2):level=1
                    if W>6 and i+j in (4,5):level+=1
                pos=(u+x+i,v+y+j)
                if mat in ('lens','eye'):
                    glow.putpixel(pos,color(ramps[mat].split()[(6 if w<=5 and h<=5 else 4 if j else 3) if mat=="lens" else 4]))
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
