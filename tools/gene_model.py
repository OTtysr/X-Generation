"""Bake the approved GeckoLib .bbmodel into Forge OBJ layers; no runtime plugin."""
from pathlib import Path
from itertools import product
from math import cos,sin,radians
import json,base64
root=Path(__file__).resolve().parents[1]
assets=root/'src/main/resources/assets/xgeneration'
models=assets/'models/block'
source=json.loads((root/'art/genetics/Gene-Modifier-Storage-Bays.bbmodel').read_text())
def save(path,obj):
    path.write_text(json.dumps(obj,indent=2)+'\n')
tex='xgeneration:block/gene_editor'
assert source['resolution']==dict(width=32,height=32)
assert len(source['textures'])==1
(assets/'textures/block/gene_editor.png').write_bytes(base64.b64decode(source['textures'][0]['source'].split(',')[1]))
def rotate(p,obj):
    if not obj.get('rotation'):return p
    off=obj['origin']
    x,y,z=[a-b for a,b in zip(p,off)]
    a,b,c=map(radians,obj['rotation'])
    y,z=y*cos(a)-z*sin(a),y*sin(a)+z*cos(a)
    x,z=x*cos(b)+z*sin(b),-x*sin(b)+z*cos(b)
    x,y=x*cos(c)-y*sin(c),x*sin(c)+y*cos(c)
    return tuple(a+b for a,b in zip((x,y,z),off))
groups={g['uuid']:g for g in source['groups']}
parents={i:groups[g['uuid']] for g in source['outliner'] for i in g['children']}
# Unique vertices in bit order x=1, y=2, z=4. Winding seen from the outside.
faces={'north':[3,2,0,1],'east':[7,3,1,5],'south':[6,7,5,4],'west':[2,6,4,0],
       'up':[2,3,7,6],'down':[4,5,1,0]}
# For each face the top-left, top-right, bottom-right, bottom-left order is clockwise.
def bake(name,glass):
    vertices={}; uvs={}; polys=[]
    for e in source['elements']:
        if (e['name']=='Tinted glass')!=glass:continue
        corners=[]
        for i in range(8):
            q=[e['to' if i&(1<<axis) else 'from'][axis] for axis in range(3)]
            x,y,z=rotate(rotate(q,e),parents[e['uuid']])
            corners.append((.5+x/16,y/16,.5+z/16))
        for side,ids in faces.items():
            f=e['faces'][side]
            if f.get('texture') is None:continue
            u,v,r,b=f['uv']
            # Sample small flat swatches away from neighbouring colours.
            margin=min(.12, (r-u)*.18, (b-v)*.18)
            u+=margin;v+=margin;r-=margin;b-=margin
            uv=[(u,v),(r,v),(r,b),(u,b)]
            refs=[]
            for i,(s,t) in zip(ids,uv):
                pt=corners[i]
                a=vertices.setdefault(pt,len(vertices)+1)
                k=uvs.setdefault((s/32,t/32),len(uvs)+1)
                refs.append(f'{a}/{k}')
            polys.append('f '+' '.join(reversed(refs)))
            if glass:polys.append('f '+' '.join(refs))
    print(name,len(polys),[(min(v),max(v)) for v in zip(*vertices)])
    lines=['mtllib gene_editor.mtl','o '+name,'usemtl editor']
    lines+=['v %.7f %.7f %.7f'%k for k in vertices]
    lines+=['vt %.7f %.7f'%k for k in uvs]
    (models/(name+'.obj')).write_text('\n'.join(lines+polys)+'\n')
    return {'loader':'forge:obj','model':'xgeneration:models/block/'+name+'.obj','textures':{'particle':tex},
            'render_type':'minecraft:translucent' if glass else 'minecraft:solid','automatic_culling':False,
            'flip_v':False,'shade_quads':not glass,'emissive_ambient':False,'ambientocclusion':False}
(models/'gene_editor.mtl').write_text('newmtl editor\nKa 0 0 0\nKd 1 1 1\nmap_Kd '+tex+'\n')
composite={'loader':'forge:composite','ambientocclusion':False,'textures':{'particle':tex},
           'children':{'body':bake('gene_editor_body',False),'pane':bake('gene_editor_pane',True)},
           'item_render_order':['body','pane']}
save(models/'gene_editor.json',composite)
def view(r,t,s):return {'rotation':r,'translation':t,'scale':[s]*3}
save(assets/'models/item/gene_editor.json',{'parent':'xgeneration:block/gene_editor','display':{
      'gui':view([17,157,0],[0,-2.65,0],.385),'fixed':view([0,180,0],[0,-3,0],.41),
      'ground':view([0,0,0],[0,2,0],.24),'thirdperson_righthand':view([12,155,0],[0,0,0],.32),
      'firstperson_righthand':view([0,158,0],[2,1,0],.29)}})
save(models/'gene_editor_part.json',{'textures':{'particle':tex},'elements':[]})
state={}
for n,d in enumerate(['north','east','south','west']):
    for i in range(5):
        state[f'facing={d},part={i}']={'model':'xgeneration:block/gene_editor' if i<2 else 'xgeneration:block/gene_editor_part','y':n*90}
save(assets/'blockstates/gene_editor.json',{'variants':state})
