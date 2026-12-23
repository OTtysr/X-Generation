"""Off-screen audit of the real cape mesh/UVs, using the game's deformation parameters.
No Minecraft launch. Neutral mannequin is illustrative, not an exported skin or gameplay pose."""
from pathlib import Path
from argparse import ArgumentParser
from math import sin, cos, atan2, pi, ceil, hypot, sqrt
import json, runpy
import numpy as np
from PIL import Image, ImageDraw, ImageFont
ROOT=Path(__file__).resolve().parent.parent
lib=runpy.run_path(str(ROOT/'tools/render_magneto_wardrobe.py'))
ASSETS=lib['ASSETS']; FACES=lib['FACES']; rotate=lib['rotate']; rawpivot=lib['rawpivot']; rawrotation=lib['rawrotation']; vertices=lib['vertices']; root_bone=lib['root_bone']; worn_fit=lib['worn_fit']; leg_spread=lib['leg_spread']; render=lib['render']; mannequin=lib['mannequin']
KEYS=('97','movie','apocalypse','doomsday')
TITLES=("CLASSIC '97","MOVIE","APOCALYPSE","DOOMSDAY")
def load_cape(key):
    raw=json.loads((ASSETS/'geo/armor/magneto'/f'{key}.geo.json').read_text(encoding='utf-8-sig'))['minecraft:geometry'][0]
    tex=np.array(Image.open(ASSETS/'textures/entity/magneto/suits/authored'/f'{key}.png').convert('RGBA'))
    bones={b['name']:b for b in raw['bones']}
    cape=bones['cape']
    p=rawpivot(cape['pivot'])
    mesh=[]; cmesh=[]
    for name,b in bones.items():
        root=root_bone(b,bones)
        for c in b.get('cubes',[]):
            origin=c['origin']; s=np.array(c['size'],float)
            v=vertices((-origin[0]-s[0],origin[1],origin[2]),s)
            v=rotate(v,rawpivot(c.get('pivot',b['pivot'])),rawrotation(c.get('rotation',(0,0,0))))
            node=b
            while node and node['name']!='cape':
                v=rotate(v,rawpivot(node['pivot']),rawrotation(node.get('rotation',(0,0,0))))
                node=bones.get(node.get('parent'))
            if node is cape:
                v=(v-p)*np.array([1.,-1.,1.]) # Minecraft's cape-root local coords, full authored cube rotations.
                out=cmesh
            else:
                v=worn_fit(v,root,name)+leg_spread(root)
                out=mesh
            for face,uv in c['uv'].items():
                if face not in FACES: continue
                u,w=uv['uv']; a,t=uv['uv_size']
                if face in ('up','down'):
                    u+=a;w+=t;a=-a;t=-t
                coords=np.array(((u,w),(u+a,w),(u+a,w+t),(u,w+t)),float)
                out.append((v[list(FACES[face])],coords,tex))
    return mesh,cmesh,p,rawrotation(cape.get('rotation',(0,0,0)))

def bilerp(q,u,v):
    return (1-v)*((1-u)*q[0]+u*q[1])+v*((1-u)*q[3]+u*q[2])

def split(quad,uv,tex,spacing=2):
    nu=max(1,ceil(max(np.linalg.norm(quad[1]-quad[0]),np.linalg.norm(quad[2]-quad[3]))/spacing))
    nv=max(1,ceil(max(np.linalg.norm(quad[3]-quad[0]),np.linalg.norm(quad[2]-quad[1]))/spacing))
    for j in range(nv):
        for i in range(nu):
            corners=[(i/nu,j/nv),((i+1)/nu,j/nv),((i+1)/nu,(j+1)/nv),(i/nu,(j+1)/nv)]
            yield np.array([bilerp(quad,u,v) for u,v in corners]),np.array([bilerp(uv,u,v) for u,v in corners]),tex

# Mirror the final game's pure deform/settle mathematics. Coordinates are model pixels.
def clamp(v,a,b):return max(a,min(b,v))
def settle(kind,speed=0,forward=0,lateral=0,vertical=0,turn=0,crouch=0,active=1,phase=2.54):
    speed=clamp(speed,0,2.2); walk=clamp(speed/.28,0,1); fw=clamp(forward/.32,0,1); ascend=clamp(vertical/.65,-1,1)
    ground=np.array([.07*walk,.55+2.35*walk+.85*fw+1.65*crouch,.20+.85*walk+.50*crouch,.22+.70*walk,.17+.16*walk])
    flying={'RISING': [.48,5.3+2*max(0,ascend),5.1,1.40,.31], 'HOVER':[.53,5.4+2*walk,4.9,1.24,.27],
            'DESCENDING':[.32,6.2,3.75,1.25,.30], 'GLIDE':[.26,8.4+2.1*walk,6.4,1.30,.35],
            'BOOST':[-.07,15.1+1.3*fw,10.9,1.52,.48], 'FALL':[.20,4.1+2.25*-min(0,ascend),3.5,1.15,.31],
            'OTHER_FLIGHT':[.39,6+4.2*walk,4.4+2.3*walk,1.2,.31], 'GROUND':[.52,5.6,4.8,1.22,.28]}[kind]
    if kind=='GROUND':active=0
    if kind=='FALL':active=max(.75,active)
    op,tr,li,ri,rate=ground+(np.array(flying)-ground)*active
    turn=clamp(turn/20,-1,1);dr=clamp(-5.25*lateral-2.1*turn,-3.4,3.4)
    return (op,tr,li,dr,-turn,ri,rate,phase)
def deform(v,qlo,qhi,state):
    op,tr,li,dr,tu,ri,rate,phase=state
    s=2*np.clip((v[...,0]-qlo[0])/(qhi[0]-qlo[0]),0,1)-1
    t=np.clip((v[...,1]-qlo[1])/(qhi[1]-qlo[1]),0,1)
    span=t**1.53;tail=t**1.42;height=t**1.24;fold=t**1.75
    wave=.68*np.sin(phase-5.15*t+1.04*s)+.32*np.sin(.72*phase-7.45*t-1.48*s+.3)
    cross=np.sin(.86*phase-4*t+1.8*s);wr=ri*fold
    x=v[...,0]*(1+op*span)+dr*tail+.27*wr*cross
    y=v[...,1]-(li*height+wr*.40*wave)
    z=v[...,2]+np.maximum(0,tr*tail+tu*s*1.05*fold+wr*(.62+.55*wave))
    return np.stack((x,y,z),axis=-1)
def warp_cape(cmesh,p,rest,state,subdivide=True):
    allp=np.concatenate([q for q,_,__ in cmesh],axis=0);lo=allp.min(axis=0);hi=allp.max(axis=0)
    d=deform(allp,lo,hi,state)
    eps=(allp[:,1]-lo[1])<1e-8
    root_max=np.linalg.norm((d-allp)[eps],axis=1).max(initial=0.)
    back_min=(d[:,2]-allp[:,2]).min()
    vv=d*np.array([1.,-1.,1.])+p
    vv=worn_fit(rotate(vv,p,rest),'body','cape')
    # Any vertex >2px below the authored shoulder root entering the actual head box?
    hi_head=((vv[:,1]>24.0)&(vv[:,1]<32.1)&(abs(vv[:,0])<4.1)&(abs(vv[:,2])<4.1)&((allp[:,1]-lo[1])>2.0)).sum()
    hem=allp[:,1]>lo[1]+.9*(hi[1]-lo[1])
    stats=(tuple((hi-lo).round(3)),round(float(np.ptp(d[hem,0])),3),round(float(np.ptp(allp[hem,0])),3),
           round(float(back_min),7),round(float(root_max),7),int(hi_head))
    result=[]
    for q,uv,tx in cmesh:
        for quad,uv,tx in split(q,uv,tx,1.9):
            a=deform(quad,lo,hi,state)
            a=rotate(a*np.array([1.,-1.,1.])+p,p,rest)
            a=worn_fit(a,'body','cape')
            result.append((a,uv,tx))
    return result,stats

def sheet(out):
    poses=[('REST / REAR',settle('GROUND'),(153,10)),
           ('HOVER / FRONT',settle('HOVER'),(-36,6)),
           ('HOVER / REAR',settle('HOVER'),(156,12)),
           ('BOOST / 3/4',settle('BOOST',speed=1.8,forward=1.8),(140,31))]
    W=1632;H=1540;CW=392;CH=332
    image=Image.new('RGB',(W,H),'#e7e8eb');d=ImageDraw.Draw(image)
    fonts=Path('C:/Windows/Fonts')
    def font(size,b=False):
        return ImageFont.truetype(str(fonts/('arialbd.ttf' if b else 'arial.ttf')),size)
    d.rectangle((0,0,W,10),fill='#4c295c');d.text((34,25),'MAGNETO / CAPE MOTION',font=font(42,True),fill='#2a2232')
    d.text((38,79),'CPU preview  •  Original geometry/UV  •  1.9 px deformation grid  •  Steady-state checkpoints',font=font(19),fill='#585661')
    for i,(title,_,__) in enumerate(poses):d.text((32+i*CW,122),title,font=font(25,True),fill='#5d3667')
    form=mannequin()
    for j,key in enumerate(KEYS):
        base,capes,p,rest=load_cape(key)
        y=158+j*(CH+8)
        for i,(title,state,ang) in enumerate(poses):
            x=32+i*CW;d.rounded_rectangle((x,y,x+CW-10,y+CH-1),radius=13,fill='#d8d9de',outline='#c6c7ce',width=2)
            d.text((x+15,y+10),TITLES[j],font=font(18,True),fill='#37333d')
            m,stat=warp_cape(capes,p,rest,state);print(key,title,'size;hem width;original hem;min rear;anchor displacement;head hits=',stat)
            layer=render(form+base+m,CW-15,CH-30,7.65 if i==3 else 8.9,*ang)
            image.paste(layer,(x+2,y+30),layer)
        # Independent pure-motion safety sweeps over every subdivided quad vertex.
        grid=np.array([v for quad,uv,tx in capes for v,_,__ in split(quad,uv,tx,1.9)])
        qarea=np.linalg.norm(np.cross(grid[:,1]-grid[:,0],grid[:,3]-grid[:,0]),axis=1)
        assert np.all(qarea>1e-8)
        ratio_min=9.
        for q in (settle('RISING',vertical=.82,forward=.24,turn=22),settle('DESCENDING',vertical=-.7,lateral=.5,turn=20),settle('BOOST',speed=2.2,forward=2.2,turn=-45),settle('GLIDE',active=.65,speed=.65,forward=.45,lateral=.4)):
            for phase in np.linspace(0,2*pi,17):
                q=q[:-1]+(phase,)
                allp=grid.reshape(-1,3);lo=allp.min(0);hi=allp.max(0)
                dest=deform(allp,lo,hi,q)
                eps=(allp[:,1]-lo[1])<1e-8
                assert np.max(np.abs(dest[eps]-allp[eps]),initial=0)<1e-9
                assert np.isfinite(dest).all() and (dest[:,2]>=allp[:,2]-1e-8).all()
                vv=worn_fit(rotate(dest*np.array([1.,-1.,1.])+p,p,rest),'body','cape')
                assert not np.any((vv[:,1]>24.0)&(vv[:,1]<32.1)&(abs(vv[:,0])<4.1)&(abs(vv[:,2])<4.1)&(allp[:,1]-lo[1]>2.0))
                dst=dest.reshape(-1,4,3)
                area=np.linalg.norm(np.cross(dst[:,1]-dst[:,0],dst[:,3]-dst[:,0]),axis=1)
                ratio_min=min(ratio_min,float(np.min(area/qarea)))
        print(key,"grid quads",len(grid),"68 checkpoints","minimum patch area ratio",round(ratio_min,4))
        assert ratio_min>.12
    d.text((35,H-14),'Cape deformation checkpoints only; neutral body is illustrative. No in-game screenshot.',anchor='ld',font=font(17),fill='#585661')
    out.parent.mkdir(parents=True,exist_ok=True);image.save(out,optimize=True)

def preview_gif(out):
    key='doomsday'
    base,capes,p,rest=load_cape(key);form=mannequin()
    # The same per-tick relaxation as MagnetoCapeMotion.advance.
    state=np.array(settle('HOVER',phase=1.1));frames=[]
    W=480;H=480
    for j in range(13):
        for k in range(2):
            t=(2*j+k)/25
            goal=np.array(settle('HOVER',speed=.16,lateral=.22*sin(2*pi*t),turn=6*sin(2*pi*t+.4)))
            oldrate=state[6]
            state[:7]+=(goal[:7]-state[:7])*np.array([.19,.20,.18,.27,.24,.23,.22])
            state[7]+=(oldrate+state[6])*.5
        cape,_=warp_cape(capes,p,rest,tuple(state))
        frame=Image.new('RGB',(W,H),'#d4d6db');d=ImageDraw.Draw(frame)
        fbold=ImageFont.truetype('C:/Windows/Fonts/arialbd.ttf',24)
        fsmall=ImageFont.truetype('C:/Windows/Fonts/arial.ttf',15)
        d.rectangle((0,0,W,8),fill='#6b344f')
        d.text((20,20),'MAGNETO / DOOMSDAY',font=fbold,fill='#292331')
        d.text((21,48),'HOVER   •   CAPE DEFORMATION PREVIEW',font=fsmall,fill='#554b58')
        layer=render(form+base+cape,W,370,10.2,145,13)
        frame.paste(layer,(0,75),layer)
        d.text((21,451),'Actual cape geometry  /  CPU motion checkpoints',font=fsmall,fill='#554b58')
        frames.append(frame)
    # Short ping-pong review for a seamless demonstration (no synthetic extra asset).
    frames=frames+frames[-2:0:-1]
    out.parent.mkdir(parents=True,exist_ok=True)
    frames[0].save(out,save_all=True,append_images=frames[1:],loop=0,duration=100,optimize=True,disposal=2)
    result=Image.open(out)
    print("GIF",result.size,result.n_frames,"frames",out.stat().st_size,"bytes",out)

if __name__=='__main__':
    p=ArgumentParser(description=__doc__);p.add_argument('--output',type=Path,default=ROOT/'art/characters/magneto-suits/cape-motion-preview.png')
    p.add_argument('--gif',type=Path);a=p.parse_args();
    if a.gif:preview_gif(a.gif)
    else:sheet(a.output);print(a.output)

