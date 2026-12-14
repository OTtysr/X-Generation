"""Rebuild the 1.20.1 factory template with Python 3 (uses nbtlib if installed, else built-in stdlib NBT writer)."""
import gzip
import io
import json
import struct
from pathlib import Path

try:
    from nbtlib import Compound, File, String, Int, List
    HAS_NBTLIB = True
except ImportError:
    HAS_NBTLIB = False
    class Int(int): pass
    class String(str): pass
    class Compound(dict): pass
    class _ListMeta(type):
        def __getitem__(cls, item):
            return lambda seq=(): _TagList(item, seq)
    class _TagList(list):
        def __init__(self, elem_type, seq=()):
            super().__init__(elem_type(x) if not isinstance(x, elem_type) else x for x in seq)
            self.elem_type = elem_type
    class List(metaclass=_ListMeta): pass
    def _tag_id(tp):
        if tp is Int: return 3
        if tp is String: return 8
        if tp is Compound: return 10
        return 9
    def _write_str(buf, s):
        b = s.encode('utf-8')
        buf.write(struct.pack('>H', len(b)))
        buf.write(b)
    def _write_payload(buf, val):
        if isinstance(val, Int):
            buf.write(struct.pack('>i', int(val)))
        elif isinstance(val, String):
            _write_str(buf, str(val))
        elif isinstance(val, Compound):
            for k, v in val.items():
                tid = 9 if isinstance(v, _TagList) else _tag_id(type(v))
                buf.write(struct.pack('>B', tid))
                _write_str(buf, k)
                _write_payload(buf, v)
            buf.write(b'\x00')
        elif isinstance(val, _TagList):
            et = _tag_id(val.elem_type) if val else 0
            buf.write(struct.pack('>Bi', et, len(val)))
            for item in val:
                _write_payload(buf, item)
        else:
            raise TypeError(f'Unsupported NBT value: {type(val)}')
    class File:
        def __init__(self, root):
            self.root = Compound(root)
        def write(self, buf):
            buf.write(b'\x0a\x00\x00')
            _write_payload(buf, self.root)

data = Path('src/main/resources/data/xgeneration')
out = Path('build/factory')
out.mkdir(exist_ok=True, parents=True)
blocks = {}
tiles = {}
def fill(x,y,z,X,Y,Z,b):
    for i in range(x,X+1):
        for j in range(y,Y+1):
            for k in range(z,Z+1):
                blocks[i,j,k]=b

def put(x,y,z,b):
    blocks[x,y,z]=b

dark='polished_blackstone_bricks'
frame='polished_deepslate'
wall='gray_concrete'
trim='light_gray_concrete'
floor='smooth_stone'
black='black_concrete'
gold='yellow_concrete'
glass='cyan_stained_glass'
light='sea_lantern'
orange='orange_concrete'
red='red_concrete'
def stripe(x,y,z,X,Z):
    for i in range(x,X+1):
        for k in range(z,Z+1):
            put(i,y,k,gold if ((i+k)//2)%2 else black)

def crate(x,y,z,face='north',rare=False):
    put(x,y,z,'barrel[facing='+face+',open=false]')
    tiles[x,y,z]={'id':'minecraft:barrel','LootTable':'xgeneration:chests/'+('factory_core' if rare else 'factory_parts')}

# Foundation and the underground assembly floor.
fill(1,0,2,31,11,38,dark)
fill(2,1,3,30,10,37,'air')
fill(2,0,3,30,0,37,floor)
fill(2,10,3,30,10,37,wall)
for z in range(4,38,5):
    fill(2,9,z,30,9,z,frame)
    for x in (3,11,21,29):
        fill(x,9,z,x+1,9,z,light)
    for x in (2,30):
        fill(x,1,z,x,9,z,trim)
        put(x,4,z,orange)
# Gantries and roller conveyors flank a clear 13-wide combat lane.
for x in (6,26):
    fill(x-2,1,17,x+2,1,32,black)
    for z in range(17,33):
        fill(x-1,1,z,x+1,1,z,frame if z%2 else 'polished_basalt[axis=x]')
    for z in (18,23,29):
        for dx in (-3,3):
            fill(x+dx,1,z,x+dx,7,z,frame)
            fill(x+dx,3,z,x+dx,4,z,orange)
        fill(x-3,8,z,x+3,8,z,gold)
        fill(x,6,z,x,7,z,'chain[axis=y]')
        put(x,5,z,'polished_blackstone')
        fill(x-1,2,z,x+1,2,z,'blue_terracotta')
        fill(x-1,3,z,x+1,3,z,'purple_terracotta')
        put(x,3,z-1,'redstone_block')
    for z in (20,27,31):
        put(x,2,z,'chiseled_deepslate')
for x in (9,23):
    stripe(x,0,16,x,33)
# Service lane behind glass, access to a one-shot shutdown panel.
fill(24,1,24,30,5,27,'air')
fill(23,1,24,23,5,27,glass)
fill(27,1,15,29,5,25,'air')
fill(27,0,14,29,0,26,'cyan_concrete')
fill(27,1,25,27,3,25,frame)
put(27,2,25,'xgeneration:factory_console[status=standby]')
for z in (17,21,25):
    put(30,3,z,light)
# Cyan directional floor beacons and warning lamp above service console
for z in (16,20,24):
    put(28,0,z,light)
put(27,4,25,'redstone_lamp[lit=true]')
put(27,5,25,'redstone_block')
fill(24,1,14,26,5,16,'air')
fill(23,1,4,23,8,16,wall)
for x in (4,8):
    for z in (6,10,14):
        fill(x,1,z,x+2,2,z,'stripped_spruce_log')
        crate(x+1,3,z)
# Circular dock and the rear vault.
for x in range(10,23):
    for z in range(19,32):
        r=(x-16)**2+(z-25)**2
        if r<=31:
            put(x,0,z,orange if r>=24 else frame if r>=11 else black)
for x,z in [(16,21),(16,29),(12,25),(20,25)]:
    put(x,0,z,light)
put(16,0,25,'xgeneration:sentinel_dock[status=standby]')
tiles[16,0,25]={'id':'xgeneration:sentinel_dock'}
fill(2,1,33,30,8,33,frame)
fill(13,1,33,19,6,33,orange)
fill(14,1,33,18,5,33,'air')
fill(15,6,33,17,6,33,light)
for x in (11,21):
    fill(x,1,36,x,4,36,light)
    crate(x,1,35)
fill(14,1,36,18,1,36,frame)
crate(16,2,36,rare=True)
for x in (14,18):
    put(x,2,36,'end_rod')
# Above ground: ribbed shell, two roof heights, sawtooth skylights.
fill(0,11,0,32,11,40,frame)
fill(1,12,2,31,24,38,'air')
fill(2,11,3,30,11,37,floor)
for x in (1,31):
    fill(x,12,3,x,20,37,wall)
    fill(x,15,4,x,18,36,glass)
    for z in range(3,38,4):
        fill(x,12,z,x,21,z,frame)
        fill(0 if x==1 else 32,12,z,0 if x==1 else 32,19,z,trim)
    fill(x,20,3,x,20,37,orange)
for z in (3,37):
    fill(1,12,z,31,20,z,wall)
    fill(1,20,z,31,20,z,orange)
    for x in (2,7,25,30):
        fill(x,12,z-1,x+1,21,z,frame)
    for x in (4,27):
        fill(x,15,z,x+2,18,z,glass)
fill(0,21,2,32,21,38,frame)
for z in (7,15,23,31):
    fill(6,21,z,26,22,z+4,trim)
    fill(7,21,z+1,25,22,z+3,glass)
    for x in (9,16,23):
        fill(x,21,z+1,x,22,z+3,frame)
    for x in (5,12,20,27):
        fill(x,20,z,x,20,z+2,light)
# Recessed hangar gate and backlit X insignia.
fill(9,12,2,23,22,3,dark)
fill(11,12,2,21,18,3,orange)
fill(12,12,2,20,17,3,'air')
fill(10,18,0,22,18,3,frame)
fill(12,18,1,20,18,1,light)
fill(12,19,2,20,25,3,black)
for i in range(5):
    put(14+i,20+i,1,light)
    put(18-i,20+i,1,light)
for x in (10,22):
    fill(x,13,1,x,17,1,light)
for x in (3,29):
    fill(x-2,22,30,x+2,23,34,wall)
    for y in range(24,33):
        fill(x-1,y,31,x+1,y,33,trim if y in (28,31) else red)
        put(x,y,32,'air')
    # Industrial smoking twin chimneys: hay bale + lit signal campfire inside open vent flue
    put(x,31,32,'hay_block[axis=y]')
    put(x,32,32,'campfire[facing=north,lit=true,signal_fire=true,waterlogged=false]')
    for dx,dz in ((-1,0),(1,0),(0,-1),(0,1)):
        put(x+dx,33,32+dz,'polished_deepslate_slab[type=bottom,waterlogged=false]')
    put(x,33,32,'air')
# Receiving bays, inspection booths and rear production line.
for x in (3,22):
    fill(x,12,19,x+7,15,26,wall)
    fill(x,13,19,x+7,14,26,glass)
    fill(x+1,12,20,x+6,14,25,'air')
    fill(x+3,12,19,x+4,14,19,'air')
    fill(x+2,15,22,x+5,15,23,light)
    crate(x+2,12,24)
    fill(x+4,12,24,x+5,12,24,'crafting_table')
for x in (5,12,20,27):
    fill(x-1,12,30,x+1,13,32,'stripped_spruce_log')
    crate(x,14,31)
    fill(x,17,30,x,19,30,'chain[axis=y]')
    put(x,16,30,'lantern[hanging=true]')
fill(2,20,30,30,20,30,gold)
# Accessible stairs descend towards +Z. Keep headroom above each tread.
for x,w in ((14,5),(27,3)):
    for z in range(6,17):
        y=17-z
        fill(x,y+1,z,x+w-1,12,z,'air')
        fill(x,y,z,x+w-1,y,z,'polished_deepslate_stairs[facing=north]')
        if y>0:fill(x,0,z,x+w-1,y-1,z,frame)
    for edge in (x-1,x+w):
        stripe(edge,11,6,edge,16)
        fill(edge,12,6,edge,12,16,'polished_deepslate_wall')
    for z in (7,11,15):
        put(x-1,17-z,z,light)
stripe(12,11,4,20,4)
fill(27,12,3,29,14,3,'air')
fill(27,15,2,29,15,2,'cyan_concrete')
put(28,15,2,light)
# Maintain an unobstructed approach to the right hand service door.
fill(27,12,2,29,14,2,'air')

# Remove floating foliage above the approach. Preserve the surrounding terrain.
fill(0,12,0,32,17,0,'air')
for x in range(33):
    if x not in (10,22):fill(x,12,1,x,17,1,'air')
for z in (17,18):
    fill(27,1,z,29,5,z,'air')
# Verify the central approach, the service route and the guard clearance.
for x,end in ((16,36),(28,25)):
    for z in range(end):
        y=max(0,min(11,17-z))
        assert blocks[x,y,z]!='air'
        assert all(blocks[x,y+h,z]=='air' for h in (1,2))
assert all(blocks[x,y,z]=='air' for x in range(14,19) for y in range(1,7) for z in range(23,28))
# Convert to a single rigid jigsaw piece. Explicit air clears the buried rooms.
palette={}
entries=List[Compound]()
blueprint=[]
for (x,y,z),block in sorted(blocks.items(),key=lambda pair:(pair[0][1],pair[0][2],pair[0][0])):
    if block not in palette:
        name,_,props=block.partition('[')
        state=Compound(Name=String(name if ':' in name else 'minecraft:'+name))
        if props:
            state['Properties']=Compound({k:String(v) for k,v in (p.split('=') for p in props[:-1].split(','))})
        palette[block]=(Int(len(palette)),state)
    entry=Compound(pos=List[Int]([x,y,z]),state=palette[block][0])
    if (x,y,z) in tiles:
        entry['nbt']=Compound({k:String(v) for k,v in tiles[x,y,z].items()})
    entries.append(entry)
    if block!='air':blueprint.append(dict(x=x,y=y,z=z,block=block))
template=File(dict(DataVersion=Int(3465),size=List[Int]([33,34,41]),
    palette=List[Compound]([v for _,v in palette.values()]),blocks=entries,entities=List[Compound]()))
raw=io.BytesIO()
template.write(raw)
(data/'structures').mkdir(exist_ok=True)
(data/'structures/sentinel_factory.nbt').write_bytes(gzip.compress(raw.getvalue(),mtime=0))
(out/'factory.json').write_text(json.dumps(dict(width=33,height=34,length=41,blocks=blueprint)))
print(len(entries),'positions',len(blueprint),'solid',len(tiles),'block entities')
