"""Build the Kree archive for Forge 1.20.1. Requires nbtlib 2.0.4."""
from pathlib import Path
from itertools import groupby
from nbtlib import Compound, File, String, Int, Byte, List
import gzip, io, json

out=Path('build/kree')
out.mkdir(exist_ok=True,parents=True)
blocks={}
tiles={}
def fill(x,y,z,X,Y,Z,b):
    for i in range(x,X+1):
        for j in range(y,Y+1):
            for k in range(z,Z+1):
                blocks[i,j,k]=b

def archive(x,z,title,pages):
    blocks[x,1,z]='lectern[facing=north,has_book=true,powered=false]'
    text=List[String]([String(json.dumps({'text':page},ensure_ascii=False)) for page in pages])
    book=Compound(id=String('minecraft:written_book'),Count=Byte(1),tag=Compound(
        title=String(title),author=String('克里远征队 · 地球站'),pages=text))
    tiles[x,1,z]=Compound(id=String('minecraft:lectern'),Book=book,Page=Int(0))

frame='polished_blackstone'
wall='deepslate_tiles'
lamp='sea_lantern'
trim='oxidized_cut_copper'
glass='magenta_stained_glass'
silver='xgeneration:kree_frame'
# Sealed octagonal pressure hull. The axial lights lead from the breach to the vault.
for x in range(35):
    for z in range(35):
        a,b=abs(x-17),abs(z-17)
        edge=min(17-a,17-b,28-a-b)
        if edge<0:continue
        for y in range(11):
            if edge==0:
                material=trim if y in (2,8) else wall
                if y in (3,4,5) and (a+b)%5==0:material='cyan_stained_glass' if y==4 else lamp
            elif y in (0,10):
                material='polished_deepslate' if (a+b)%5 else 'deepslate_bricks'
                if a in (3,11) or b in (3,11):material=trim
                if a==3 and b%4==0 or b==3 and a%4==0:material=lamp
            elif edge==1 and y in (1,9):material=frame
            else:material='air'
            blocks[x,y,z]=material

# Repeated arches and teal inset strip lighting.
for z in (5,12,22,29):
    for s in (-1,1):
        x=17+s*6
        fill(x-1,1,z,x+1,9,z,frame)
        fill(x,2,z,x,8,z,trim)
        fill(x,3,z,x,6,z,lamp)
        for i in range(3):
            fill(x-s*(i+1),6+i,z,x-s*(i+1),9,z,trim)
    fill(12,9,z,22,9,z,frame)
    fill(16,9,z,18,9,z,lamp)

# Mirrored observation bays, including two abandoned, cracked pods.
for x in (5,29):
    for z in (9,17,25):
        for y in (1,6):
            fill(x-2,y,z-2,x+2,y,z+2,frame)
            fill(x-1,y,z-1,x+1,y,z+1,trim)
            blocks[x,y,z]=lamp
        fill(x-1,2,z-1,x+1,5,z+1,'cyan_stained_glass')
        fill(x,2,z,x,5,z,'air')
        for i in (-1,1):
            for j in (-1,1):
                fill(x+i,2,z+j,x+i,5,z+j,'polished_basalt')
        if z==17:
            fill(x+(1 if x==5 else -1),2,z,x+(1 if x==5 else -1),4,z,'air')
            blocks[x,2,z]='cobweb'
        else:
            fill(x,2,z,x,3,z,'bone_block')
            blocks[x,4,z]='skeleton_skull'
        fill(x,7,z,x,9,z,'chain')

# Suspended concentric diamond rings over a 3x3 Terrigen chamber.
for radius,y in [(7,8),(5,7),(3,6)]:
    for i in range(-radius,radius+1):
        for s in (-1,1):
            blocks[17+i,y,17+s*(radius-abs(i))]=lamp if i%3==0 else 'purpur_block'
for i in range(-4,5):
    for j in range(-4,5):
        if abs(i)+abs(j) in (3,4):
            blocks[17+i,0,17+j]='amethyst_block' if i*j else 'pearlescent_froglight'
for y in (0,4):
    fill(16,y,16,18,y,18,'smooth_quartz')
for x in (16,18):
    for z in (16,18):
        fill(x,1,z,x,3,z,silver)
    fill(x,1,17,x,3,17,glass)
fill(17,1,18,17,3,18,glass)
blocks[17,4,17]=lamp
blocks[17,0,17]='xgeneration:terrigen_chamber'
for x in (15,19):
    fill(x,1,17,x,4,17,'quartz_pillar')
    blocks[x,3,16]='amethyst_cluster[facing=north]'
    blocks[x,4,17]='pearlescent_froglight'
fill(16,5,17,18,5,17,'purpur_pillar')
for x in (16,18):
    blocks[x,4,16]=silver
blocks[17,4,16]='chiseled_quartz_block'
# Four surface scars in the hull are visible from adjacent caves.
for i in (0,34):
    for x in (15,19):
        blocks[x,4,i]='xgeneration:terrigen_ore'
        blocks[i,4,x]='xgeneration:terrigen_ore'
for x in (11,23):
    for z in (8,26):
        fill(x-1,1,z-1,x+1,1,z+1,frame)
        blocks[x,2,z]='xgeneration:terrigen_ore'
        blocks[x,3,z]='amethyst_cluster[facing=up]'
archive(17,6,'地球站 · 初见',[
    '克里远征队 / 地球站\n\n他们还不会冶炼金属，却已经给星星取了名字。今晚，一个孩子指着哈拉的方向，问我那里有没有人。\n\n我没有回答。','我们把远古人类带进两侧的观察舱。改造结束后，他们看起来与从前一样。\n\n指挥官说，变化会留给他们的后代。'])
archive(14,14,'地球站 · 第二代',[
    '观察记录 / 第二代\n\n女孩从粉红色的雾里走出来，掌心托着一团光。她的父母站在玻璃外，叫着她的名字。\n\n这是我们第一次听到他们说“异人”。','泰瑞根水晶唤醒了沉睡的印记。每个人走出舱门时都不一样。\n\n未觉醒者站在紫色舱芯上，手持水晶对脚下使用，保持五秒。离开即中止。'])
archive(20,27,'地球站 · 撤离',[
    '封存令 / 最后一班\n\n撤离时，运载舱在地下断裂。散落的晶体嵌进岩层，到今天仍与本站共鸣。\n\n余下的水晶封存在尽头的木桶里。','指挥官命我销毁所有地球站档案。\n\n我只删去了孩子们的去向。'])
fill(14,1,30,20,1,32,frame)
fill(15,2,31,19,2,31,trim)
blocks[17,2,30]='barrel[facing=north,open=false]'
tiles[17,2,30]=Compound(id=String('minecraft:barrel'),LootTable=String('xgeneration:chests/kree_vault'))
for x in (14,20):
    fill(x,2,31,x,5,31,'purpur_pillar')
    blocks[x,6,31]=lamp
for z in range(2,33):
    if z not in (6,17,18,30,31,32):
        assert all(blocks[17,y,z]=='air' for y in (1,2))
palette={}
entries=List[Compound]()
solid=[]
for (x,y,z),block in sorted(blocks.items(),key=lambda e:e[0][::-1]):
    if block not in palette:
        name,_,props=block.partition('[')
        state=Compound(Name=String(name if ':' in name else 'minecraft:'+name))
        if props:
            state['Properties']=Compound({k:String(v) for k,v in (p.split('=') for p in props[:-1].split(','))})
        palette[block]=(Int(len(palette)),state)
    entry=Compound(pos=List[Int]([x,y,z]),state=palette[block][0])
    if (x,y,z) in tiles:entry['nbt']=tiles[x,y,z]
    entries.append(entry)
    if block!='air':solid.append(dict(x=x,y=y,z=z,block=block))
template=File(dict(DataVersion=Int(3465),size=List[Int]([35,11,35]),
    palette=List[Compound]([v for _,v in palette.values()]),blocks=entries,entities=List[Compound]()))
raw=io.BytesIO()
template.write(raw)
Path('src/main/resources/data/xgeneration/structures/kree_lab.nbt').write_bytes(gzip.compress(raw.getvalue(),mtime=0))
(out/'kree_lab.json').write_text(json.dumps(dict(width=35,height=11,length=35,blocks=solid)))
print(len(entries),'positions',len(solid),'solid')

# Preview-only commands omit air and block entities. Keep each horizontal run contiguous.
commands=[]
for (y,z),row in groupby(sorted(solid,key=lambda b:(b['y'],b['z'],b['x'])),lambda b:(b['y'],b['z'])):
    for name,run in groupby(row,lambda b:b['block']):
        xs=[b['x'] for b in run]
        for _,group in groupby(enumerate(xs),lambda t:t[1]-t[0]):
            cells=list(group)
            commands.append(f"/fill ~{cells[0][1]} ~{y} ~{z} ~{cells[-1][1]} ~{y} ~{z} {name}")
(out/'kree_lab_fills.txt').write_text('\n'.join(commands))
