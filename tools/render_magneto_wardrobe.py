"""Neutral worn previews of the shipped Magneto geometry and texture atlases.

This software rasterizer reads the final .geo.json and PNG resources: no MC launch,
no skin download, no writes to game assets. The small neutral player form exists
only in this preview. Default output is separate from the earlier preview image.
Requires Pillow and NumPy.
"""
from argparse import ArgumentParser
from math import radians, sin, cos, ceil, floor
from pathlib import Path
import json
import numpy as np
from PIL import Image, ImageDraw, ImageFont, ImageFilter

ROOT=Path(__file__).resolve().parents[1]
ASSETS=ROOT/"src/main/resources/assets/xgeneration"
KEYS=("97","movie","apocalypse","doomsday")
TITLES=("经典 97","逆转未来","电影 · 天启","复联 5")
ENGLISH=("CLASSIC '97","DAYS OF FUTURE PAST","APOCALYPSE","DOOMSDAY")
CAPTIONS=("绯红制服 / 紫色披风","酒紫甲胄 / 深色长裤","红褐装甲 / 金属分层","深红制服 / 黑色披风")
# Bedrock's raw X is reversed from the author's Blockbench and player X.
# On the restored authored coordinates, north faces look toward -Z.
FACES={"north":(3,2,1,0),"east":(2,6,5,1),"south":(6,7,4,5),
       "west":(7,3,0,4),"up":(7,6,2,3),"down":(0,1,5,4)}

def rotate(v,pivot,r):
    a,b,c=[radians(float(n)) for n in r]
    ax=np.array(((1,0,0),(0,cos(a),-sin(a)),(0,sin(a),cos(a))))
    ay=np.array(((cos(b),0,sin(b)),(0,1,0),(-sin(b),0,cos(b))))
    az=np.array(((cos(c),-sin(c),0),(sin(c),cos(c),0),(0,0,1)))
    return (v-pivot)@(az@ay@ax).T+pivot

def rawpivot(p): return np.array((-p[0],p[1],p[2]))
def rawrotation(r): return (-r[0],-r[1],r[2])
def vertices(origin,size):
    x,y,z=origin; X,Y,Z=np.array(origin)+size
    return np.array(((x,y,z),(X,y,z),(X,Y,z),(x,Y,z),(x,y,Z),(X,y,Z),(X,Y,Z),(x,Y,Z)),float)

def root_bone(b,bones):
    while b.get("parent"):
        b=bones[b["parent"]]
    return b["name"]

def leg_spread(name):
    # Slight, consistent neutral stance, not a stretched armor model.
    if name in ("right_leg","left_leg"):
        return np.array((-.34 if name=="right_leg" else .34,0,0))
    return 0

def worn_fit(v,root,name):
    # Mirror the per-slot immutable fit of MagnetoSuitClient; center offsets
    # are expressed in this Y-up, Minecraft-pixel world frame.
    pivot=(0,18,0); scale=(1.027,1.015,1.04)
    if root=='head':
        pivot=(0,28,0); scale=(1.035,1.02,1.035)
    elif root in ('right_arm','left_arm'):
        pivot=(-6 if root=='right_arm' else 6,18,0); scale=(1.043,1.015,1.043)
    elif root in ('right_leg','left_leg'):
        pivot=(-1.9 if root=='right_leg' else 1.9,6,0)
        scale=(1.075,1.026,1.08) if name in ('right_boot','left_boot') else (1.045,1.015,1.045)
    return (v-np.array(pivot))*np.array(scale)+pivot
def load(key):
    raw=json.loads((ASSETS/"geo/armor/magneto"/(key+".geo.json")).read_text(encoding="utf-8-sig"))["minecraft:geometry"][0]
    tex=np.array(Image.open(ASSETS/"textures/entity/magneto/suits/authored"/(key+".png")).convert("RGBA"))
    bones={b["name"]:b for b in raw["bones"]}
    mesh=[]
    for name,b in bones.items():
        root=root_bone(b,bones)
        for c in b.get("cubes",[]):
            p=c["origin"]; s=np.array(c["size"],float)
            v=vertices((-p[0]-s[0],p[1],p[2]),s)
            v=rotate(v,rawpivot(c.get("pivot",b["pivot"])),rawrotation(c.get("rotation",(0,0,0))))
            node=b
            while node:
                v=rotate(v,rawpivot(node["pivot"]),rawrotation(node.get("rotation",(0,0,0))))
                node=bones.get(node.get("parent"))
            v=worn_fit(v,root,name)+leg_spread(root)
            for face,uv in c["uv"].items():
                if face not in FACES: continue
                u,w=uv["uv"]; a,t=uv["uv_size"]
                if face in ("up","down"):
                    # Gecko export uses reversed UV size for those horizontal faces.
                    u+=a;w+=t;a=-a;t=-t
                coords=np.array(((u,w),(u+a,w),(u+a,w+t),(u,w+t)),float)
                mesh.append((v[list(FACES[face])],coords,tex))
    return mesh

def mannequin():
    """Neutral pixel face and plain body under the wearable, preview pixels only."""
    skin=Image.new("RGBA",(32,32),(189,154,124,255))
    d=ImageDraw.Draw(skin)
    skinface=("#c3a087","#d6b497","#a58069","#70574c","#b8af9b")
    # 8x8 front, no reference to user's personal skin; visible pupils, brows and mouth.
    d.rectangle((0,0,7,7),fill=skinface[0])
    d.rectangle((0,0,7,1),fill="#5d514b")
    d.point((0,2),fill="#6d5a51");d.point((7,2),fill="#6d5a51")
    d.line((2,2,5,2),fill=skinface[1])
    for i in (1,5):
        d.line((i,3,i+1,3),fill=skinface[3])
        d.point((i,4),fill="#e2dbd1");d.point((i+1,4),fill="#5b6269")
    d.line((3,4,3,5),fill=skinface[1]);d.point((4,5),fill=skinface[2])
    d.line((3,6,4,6),fill="#795748");d.line((2,7,5,7),fill=skinface[2])
    d.rectangle((8,0,15,7),fill="#c1a28a")
    d.rectangle((8,0,15,1),fill="#5d514b");d.rectangle((8,2,9,5),fill="#6c5950")
    d.rectangle((11,3,12,5),fill="#aa8670");d.point((12,4),fill="#d1ab91")
    d.rectangle((16,0,23,7),fill="#60534e");d.rectangle((16,5,23,7),fill="#b89379")
    d.rectangle((24,0,31,7),fill="#60534e")
    d.rectangle((0,8,7,15),fill="#b48e74")
    d.rectangle((8,8,15,15),fill="#4a4b55")
    skin=np.array(skin)
    mesh=[]
    def add(p,s,uvs,offset=0):
        v=vertices(p,s)+offset
        for face,idx in FACES.items():
            u,w,a,t=uvs.get(face,uvs["default"])
            coords=np.array(((u,w),(u+a,w),(u+a,w+t),(u,w+t)),float)
            mesh.append((v[list(idx)],coords,skin))
    add((-4,24,-4),(8,8,8),{"default":(8,0,8,8),"north":(0,0,8,8),"south":(16,0,8,8),"up":(24,0,8,8),"down":(0,8,8,8)})
    add((-4,12,-2),(8,12,4),{"default":(8,8,8,8)})
    for sign in (-1,1):
        add((sign*6-2,12,-2),(4,12,4),{"default":(0,8,8,8)})
        add((sign*2-2,0,-2),(4,12,4),{"default":(8,8,8,8)},offset=np.array((sign*.34,0,0)))
    return mesh

def render(mesh,w,h,scale,yaw,pitch):
    yaw,pitch=radians(yaw),radians(pitch)
    C=np.array(((cos(yaw),0,sin(yaw)),(-sin(yaw)*sin(pitch),cos(pitch),cos(yaw)*sin(pitch)),
                (sin(yaw)*cos(pitch),sin(pitch),-cos(yaw)*cos(pitch))))
    eye=np.array((0,16.1,0))
    rgba=np.zeros((h,w,4),dtype=np.uint8)
    depth=np.full((h,w),-np.inf)
    # Modest directional lighting preserves colors from the actual pixel atlas.
    for v,uv,tex in mesh:
        normal=np.cross(v[1]-v[0],v[2]-v[0])
        mag=np.linalg.norm(normal)
        if mag<1e-9:continue
        normal/=mag
        cv=(v-eye)@C.T
        light=np.clip(.90+.14*abs(normal[1])+.09*max(0,-normal[2])+.04*normal[0],.81,1.15)
        q=cv.copy();q[:,0]=w/2+cv[:,0]*scale;q[:,1]=h/2-cv[:,1]*scale
        # Render two-sided texture-cutout surfaces. Transparent pixels never write depth.
        for ids in ((0,1,2),(0,2,3)):
            a,b,c=q[list(ids)]
            tu=uv[list(ids)]
            x0=max(0,floor(min(a[0],b[0],c[0])));x1=min(w-1,ceil(max(a[0],b[0],c[0])))
            y0=max(0,floor(min(a[1],b[1],c[1])));y1=min(h-1,ceil(max(a[1],b[1],c[1])))
            if x1<x0 or y1<y0:continue
            xx,yy=np.meshgrid(np.arange(x0,x1+1)+.5,np.arange(y0,y1+1)+.5)
            denom=(b[1]-c[1])*(a[0]-c[0])+(c[0]-b[0])*(a[1]-c[1])
            if abs(denom)<1e-8:continue
            aa=((b[1]-c[1])*(xx-c[0])+(c[0]-b[0])*(yy-c[1]))/denom
            bb=((c[1]-a[1])*(xx-c[0])+(a[0]-c[0])*(yy-c[1]))/denom
            cc=1-aa-bb
            zz=aa*a[2]+bb*b[2]+cc*c[2]
            zb=depth[y0:y1+1,x0:x1+1]
            take=(aa>=-1e-8)&(bb>=-1e-8)&(cc>=-1e-8)&(zz>=zb-1e-7)
            if not take.any():continue
            pos=aa[...,None]*tu[0]+bb[...,None]*tu[1]+cc[...,None]*tu[2]
            col=tex[np.floor(pos[...,1]).astype(int).clip(0,tex.shape[0]-1),np.floor(pos[...,0]).astype(int).clip(0,tex.shape[1]-1)].copy()
            take&=col[...,3]>=128
            col[...,:3]=(col[...,:3].astype(float)*light).clip(0,255).astype(np.uint8)
            rgba[y0:y1+1,x0:x1+1][take]=col[take]
            zb[take]=zz[take]
    return Image.fromarray(rgba)

def sheet(output):
    W,H=2048,1788; bg="#e2e4e8"; ink="#202436"; muted="#666a78"; accent="#982e4b"
    image=Image.new("RGB",(W,H),bg); d=ImageDraw.Draw(image)
    font_dir=Path("C:/Windows/Fonts")
    def font(sz,b=False):
        for name in (("msyhbd.ttc","msyh.ttc","segoeuib.ttf") if b else ("msyh.ttc","segoeui.ttf")):
            path=font_dir/name
            if path.exists():return ImageFont.truetype(str(path),sz)
        return ImageFont.load_default(size=sz)
    d.text((44,30),"X-GENERATION / ARMORY",font=font(22,True),fill=accent)
    d.text((42,54),"MAGNETO   万磁王",font=font(60,True),fill=ink)
    d.text((44,132),"四套战衣 · 实际游戏模型和 64×64 像素贴图",font=font(24),fill=muted)
    d.text((W-44,145),"统一比例 / 中性玩家示意",anchor="ra",font=font(21),fill=muted)
    cols=[62+488*i for i in range(4)]; width=460
    ytitle=193
    for i,x in enumerate(cols):
        d.rounded_rectangle((x,ytitle,x+width,1726),radius=18,fill="#d2d5da",outline="#bac0c7",width=2)
        d.text((x+22,ytitle+12),f"0{i+1}",font=font(21,True),fill=accent)
        d.text((x+84,ytitle+9),TITLES[i],font=font(29,True),fill=ink)
        d.text((x+22,ytitle+56),ENGLISH[i],font=font(15,True),fill=muted)
        d.text((x+22,ytitle+82),CAPTIONS[i],font=font(19),fill=muted)
    views=("正面 / FRONT","侧斜 / 3/4","背面 / REAR")
    angles=((0,0),(-36,5),(180,0))
    top=315;cell_h=465
    form=mannequin()
    for i,key in enumerate(KEYS):
        mesh=form+load(key)
        x=cols[i]
        for j,(view,angle) in enumerate(zip(views,angles)):
            y=top+j*cell_h
            d.line((x+20,y,x+width-20,y),fill="#bec2ca",width=2)
            d.text((x+22,y+12),view,font=font(17,True),fill=muted)
            shadow=Image.new("RGBA",(width,cell_h-48))
            ImageDraw.Draw(shadow).ellipse((width//2-85,cell_h-79,width//2+85,cell_h-55),fill=(37,37,47,33))
            shadow=shadow.filter(ImageFilter.GaussianBlur(9))
            image.paste(shadow,(x,y+48),shadow)
            layer=render(mesh,width,cell_h-49,12.35,*angle)
            image.paste(layer,(x,y+48),layer)
    d.text((62,1741),"预览中的脸和手仅为中性示意；实际装备保留玩家皮肤。",font=font(19),fill=muted)
    d.text((W-62,1741),"正面 / 侧斜 / 背面 · 静态预览",anchor="ra",font=font(19),fill=muted)
    output.parent.mkdir(parents=True,exist_ok=True)
    image.save(output,optimize=True)

if __name__=="__main__":
    p=ArgumentParser(description=__doc__)
    p.add_argument("--output",type=Path,default=ROOT/"art/characters/magneto-suits/preview-final.png")
    a=p.parse_args();sheet(a.output);print(a.output)
