"""Compile the author's exact Blockbench project as a textured Forge item.
Run only with the actual .bbmodel; no screenshot reconstruction or replacement paint.
"""
import argparse, base64, io, json, math
from collections import defaultdict
from pathlib import Path
from PIL import Image

parser=argparse.ArgumentParser(description=__doc__)
parser.add_argument('source',type=Path,help='Original .bbmodel, with textures embedded or next to the project')
inp=parser.parse_args().source
root=Path(__file__).resolve().parents[1]
assets=root/'src/main/resources/assets/xgeneration'
src=json.loads(inp.read_text(encoding='utf-8-sig'))
assert src.get('elements') and src.get('textures'),'missing geometry or texture; export the full project'
groups={g['uuid']:g for g in src.get('groups',[]) if 'uuid' in g}
routes={}
def visit(x,anc=()):
    if isinstance(x,str):
        routes[x]=anc
    elif isinstance(x,dict):
        props={**groups.get(x.get('uuid'),{}),**x}
        if props.get('visibility',True) and props.get('export',True):
            for e in x.get('children',[]):visit(e,(props,*anc))
        else:
            for e in x.get('children',[]):visit(e,({'visibility':False},*anc))
for o in src.get('outliner',[]):visit(o)

def rotate(p, data):
    rx,ry,rz=(math.radians(v) for v in data.get('rotation',[0,0,0]))
    if not (rx or ry or rz):return tuple(p)
    o=data.get('origin',[0,0,0])
    x,y,z=[v-pivot for v,pivot in zip(p,o)]
    y,z=y*math.cos(rx)-z*math.sin(rx),y*math.sin(rx)+z*math.cos(rx)
    x,z=x*math.cos(ry)+z*math.sin(ry),-x*math.sin(ry)+z*math.cos(ry)
    x,y=x*math.cos(rz)-y*math.sin(rz),x*math.sin(rz)+y*math.cos(rz)
    return tuple(v+pivot for v,pivot in zip((x,y,z),o))

resolution=src.get('resolution',{})
textures=[]
refs={}
for i,raw in enumerate(src['textures']):
    content=raw.get('source','')
    if content.startswith('data:image/png;base64,'):
        data=base64.b64decode(content.split(',',1)[1],validate=True)
    else:
        nearby=inp.parent/Path(raw.get('relative_path') or raw.get('name','')).name
        if not nearby.is_file():raise ValueError(f'export embedded PNG texture for {raw.get("name","texture")}')
        data=nearby.read_bytes()
    raster=Image.open(io.BytesIO(data)).convert('RGBA')
    uw=raw.get('uv_width') or resolution.get('width') or raster.width
    uh=raw.get('uv_height') or resolution.get('height') or raster.height
    if uw<=0 or uh<=0:raise ValueError('invalid per-texture UV size')
    textures.append((raster,uw,uh,data))
    refs[i]=i
    refs[str(i)]=i
    if raw.get('uuid'):refs[raw['uuid']]=i

winding={'north':[3,2,0,1],'east':[7,3,1,5],'south':[6,7,5,4],'west':[2,6,4,0],
         'up':[2,3,7,6],'down':[4,5,1,0]}
polys=defaultdict(list)
density=[]
physical=[]
for e in src['elements']:
    if not e.get('export',True) or not e.get('visibility',True):continue
    path=routes.get(e.get('uuid'),())
    if any(not g.get('visibility',True) for g in path):continue
    if e.get('type','cube')!='cube':raise ValueError('exporter supports the original cuboids only')
    inflate=e.get('inflate',0)
    raw=[tuple(e['to' if idx&(1<<axis) else 'from'][axis]+(inflate if idx&(1<<axis) else -inflate) for axis in range(3)) for idx in range(8)]
    coords=[]
    for p in raw:
        p=rotate(p,e)
        for g in path:p=rotate(p,g)
        coords.append(p)
    physical.extend(coords)
    for side,ids in winding.items():
        face=e.get('faces',{}).get(side)
        if not face or face.get('texture') is None:continue
        tex=refs[face['texture']]
        img,uw,uh,_=textures[tex]
        u1,v1,u2,v2=face['uv']
        if min(u1,u2,v1,v2)<-1e-4 or max(u1,u2)>uw+1e-4 or max(v1,v2)>uh+1e-4:
            raise ValueError(f'UV outside source texture on {e.get("name")} {side}: {face["uv"]}, atlas {uw}×{uh}')
        if abs(u2-u1)<1e-7 or abs(v2-v1)<1e-7:continue
        uv=[(u1/uw,v1/uh),(u2/uw,v1/uh),(u2/uw,v2/uh),(u1/uw,v2/uh)]
        turns=(int(face.get('rotation',0))//90)%4
        if turns:uv=uv[-turns:]+uv[:-turns]
        alpha=img.crop((math.floor(min(u1,u2)*img.width/uw),math.floor(min(v1,v2)*img.height/uh),
            math.ceil(max(u1,u2)*img.width/uw),math.ceil(max(v1,v2)*img.height/uh))).getchannel('A').getextrema()
        if alpha[1]==0:continue
        kind='translucent' if alpha[0]<255 else 'solid'
        lengths=(math.dist(coords[ids[0]],coords[ids[1]]),math.dist(coords[ids[1]],coords[ids[2]]))
        if not all(length>1e-6 for length in lengths):continue
        dims=(abs(u2-u1)*img.width/uw,abs(v2-v1)*img.height/uh)
        if turns%2:dims=dims[::-1]
        dx,dy=(x/y for x,y in zip(dims,lengths))
        if min(dx,dy)>0 and max(dx,dy)/min(dx,dy)>1.5:density.append((e.get('name'),side,round(dx,3),round(dy,3)))
        polys[kind].append((tex,[(coords[idx],uv[k]) for k,idx in enumerate(ids)]))
assert polys
bounds=[(min(xs),max(xs)) for xs in zip(*physical)]
center=[(lo+hi)/2 for lo,hi in bounds]
factor=1/max(hi-lo for lo,hi in bounds)
model_dir=assets/'models/item'
tex_dir=assets/'textures/item'
item='gene_storage'
used=sorted({n for layer in polys.values() for n,_ in layer})
for i in used:
    # Retain the source PNG bytes; no blending, resizing or repainting.
    (tex_dir/f'{item}_{i}.png').write_bytes(textures[i][3])
material=''.join(f'newmtl panel{i}\nKa 0 0 0\nKd 1 1 1\nmap_Kd xgeneration:item/{item}_{i}\n\n' for i in used)
(model_dir/f'{item}.mtl').write_text(material)
models={}
particle=f'xgeneration:item/{item}_{used[0]}'
for layer,faces in polys.items():
    vertices={};uvs={};commands=[]
    for i in used:
        commands.append(f'usemtl panel{i}')
        for tex,face in faces:
            if tex!=i:continue
            indices=[]
            for p,uv in face:
                q=tuple(.5+(x-c)*factor for x,c in zip(p,center))
                a=vertices.setdefault(q,len(vertices)+1)
                b=uvs.setdefault(uv,len(uvs)+1)
                indices.append(f'{a}/{b}')
            commands.append('f '+' '.join(reversed(indices)))
            if layer=='translucent':
                commands.append('f '+' '.join(indices))
    out=[f'mtllib {item}.mtl',f'o {item}_{layer}']+['v %.7f %.7f %.7f'%v for v in vertices]+['vt %.7f %.7f'%v for v in uvs]+commands
    (model_dir/f'{item}_{layer}.obj').write_text('\n'.join(out)+'\n')
    models[layer]={'loader':'forge:obj','model':f'xgeneration:models/item/{item}_{layer}.obj',
        'render_type':f'minecraft:{layer}','automatic_culling':False,'flip_v':False,'shade_quads':layer=='solid',
        'emissive_ambient':False,'textures':{'particle':particle}}
orders=[k for k in ('solid','translucent') if k in models]
def view(rot,trans,scale):
    return {'rotation':rot,'translation':trans,'scale':[scale]*3}
item_model={
    'loader':'forge:composite','ambientocclusion':False,'gui_light':'front','textures':{'particle':particle},
    'children':models,'item_render_order':orders,'display':{
        'gui':view([10,155,0],[0,0,0],.87),'ground':view([1,0,0],[0,2.6,0],.42),
        'fixed':view([0,180,0],[0,0,0],.86),'thirdperson_righthand':view([0,180,0],[0,1,0],.56),
        'thirdperson_lefthand':view([0,180,0],[0,1,0],.56),'firstperson_righthand':view([0,145,0],[0,1,0],.60),
        'firstperson_lefthand':view([0,215,0],[0,1,0],.60)}}
(model_dir/f'{item}.json').write_text(json.dumps(item_model,indent=2)+'\n')
print('Exported original faces:',{k:len(v) for k,v in polys.items()},'bounds:',bounds)
print('Uneven source UV density (review, never redraw automatically):',density)
