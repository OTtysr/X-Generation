"""Side-by-side cape audit in the actual Palladium full-propulsion orientation.
All geometry/texture from the current original suit; no game behavior is changed."""
from pathlib import Path
from math import sin,cos
import runpy, numpy as np,json
from PIL import Image,ImageDraw,ImageFont
ROOT=Path(__file__).resolve().parent.parent
M=runpy.run_path(str(ROOT/'tools/render_magneto_cape_motion.py'))
rawpivot=M['rawpivot'];rawrotation=M['rawrotation'];rotate=M['rotate'];vertices=M['vertices'];worn_fit=M['worn_fit'];FACES=M['FACES'];root_bone=M['root_bone']
ASSETS=M['ASSETS'];render=M['render'];form=M['mannequin']();warp_cape=M['warp_cape']
def tagged_body(key):
    geo=json.loads((ASSETS/'geo/armor/magneto'/f'{key}.geo.json').read_text(encoding='utf-8-sig'))['minecraft:geometry'][0]
    tex=np.array(Image.open(ASSETS/'textures/entity/magneto/suits/authored'/f'{key}.png').convert('RGBA'))
    bones={b['name']:b for b in geo['bones']};bodymesh=[]
    for name,b in bones.items():
        root=root_bone(b,bones)
        if name=='cape':continue
        for c in b.get('cubes',[]):
            p=c['origin'];s=np.array(c['size'],float)
            v=vertices((-p[0]-s[0],p[1],p[2]),s)
            v=rotate(v,rawpivot(c.get('pivot',b['pivot'])),rawrotation(c.get('rotation',(0,0,0))))
            node=b
            while node:
                v=rotate(v,rawpivot(node['pivot']),rawrotation(node.get('rotation',(0,0,0))))
                node=bones.get(node.get('parent'))
            v=worn_fit(v,root,name)
            for face,uv in c['uv'].items():
                if face not in FACES:continue
                u,w=uv['uv'];a,t=uv['uv_size']
                if face in ('up','down'):u+=a;w+=t;a=-a;t=-t
                coords=np.array(((u,w),(u+a,w),(u+a,w+t),(u,w+t)),float)
                bodymesh.append((v[list(FACES[face])],coords,tex,root))
    # Existing wardrobe mannequin limbs only fill armor openings; neutral head not included in exported art.
    labels=['head','body','right_arm','right_leg','left_arm','left_leg']
    return [(v,uv,tex,labels[i//6]) for i,(v,uv,tex) in enumerate(form)]+bodymesh
def pose(mesh,pitch):
    # Full propulsion in Palladium 4.5.10 FlightAnimation.propelled:
    # propulsion * (headPitch + 80 deg) + (1-propulsion) * 30*forward.
    # Minecraft to model Y-up means a NEGATIVE pitch.
    root=np.array((0,16.,0))
    posed=[]
    for v,uv,t,bone in mesh:
        if bone=='head':
            # Magneto animated head tracks crosshair instead of remaining downward; the head is
            # relative to the prone torso (80 deg of gaze compensation at steady propulsion).
            v=rotate(v,np.array((0,24.,0)),(80,0,0))
        if bone.endswith('_leg'):
            sign=-1 if bone.startswith('right') else 1
            # Full-propulsion FlightAnimation leg bend 15 deg in model X (Y-up inverse).
            v=rotate(v,np.array((2*sign,12.,0)),(-15,0,0))
        if bone.endswith('_arm'):
            # MagnetoLevitationPose.SweptArms full native blend, neutral grip:
            # model X17, RZ +8 / LZ -8; authored Y-up flips X/Z.
            s=-1 if bone.startswith('right') else 1
            v=rotate(v,np.array((5*s,22.,0)),(-17,0,8*s))
        v=rotate(v,root,(-(80+pitch),0,0))
        posed.append((v+np.array((0,-4.4,0)),uv,t))
    return posed
def draw():
    key='doomsday'
    _,capes,p,rest=M['load_cape'](key)
    tags=tagged_body(key)
    before=(-.07,16.4,10.9,0,0,1.52,.48,2.54)
    after=(-.07,1.15,-2.40,0,0,.63,.44,2.54)
    W,H=1240,830;CW,CH=592,326
    page=Image.new('RGB',(W,H),'#e4e5e9');d=ImageDraw.Draw(page)
    fdir=Path('C:/Windows/Fonts')
    def font(n,b=False):return ImageFont.truetype(str(fdir/('arialbd.ttf' if b else 'arial.ttf')),n)
    d.rectangle((0,0,W,9),fill='#633052')
    d.text((28,20),'MAGNETO / PROPULSION CAPE UPDATE',font=font(33,True),fill='#282331')
    d.text((30,60),'Palladium full propulsion  •  DOOMSDAY  •  Same suit, same body orientation, same UVs',font=font(18),fill='#514b58')
    for i,title in enumerate(('BEFORE  /  CAPE LIFTS AWAY FROM BACK','AFTER  /  CAPE FOLLOWS THE LEGS')):
        d.text((30+i*612,93),title,font=font(19,True),fill=('#934457' if i==0 else '#3a6959'))
    for j,(title,pitch) in enumerate((('LEVEL FLIGHT  /  ROOT 80°',0),('DIVE 30°  /  ROOT 110°',30))):
        yy=125+j*340
        for i,state in enumerate((before,after)):
            xx=28+i*612
            d.rounded_rectangle((xx,yy,xx+CW,yy+CH),radius=12,fill='#d7d9df',outline='#bec0c8',width=2)
            d.text((xx+15,yy+9),title,font=font(17,True),fill='#39343f')
            mesh,_=warp_cape(capes,p,rest,state);cape=[(q,uv,tx,'cape') for q,uv,tx in mesh]
            layer=render(pose(tags+cape,pitch),CW-4,CH-32,9.0,96,9)
            page.paste(layer,(xx+2,yy+31),layer)
        print(title,'old/new cape trail',before[1],after[1],'lift',before[2],after[2])
    d.text((30,810),'CPU preview of real cape deformation; stable propulsion orientation from Palladium 4.5.10, not a live screenshot.',font=font(16),fill='#5b5360')
    out=ROOT/'art/characters/magneto-suits/cape-boost-before-after.png';page.save(out,optimize=True);print(out)
if __name__=='__main__':draw()

