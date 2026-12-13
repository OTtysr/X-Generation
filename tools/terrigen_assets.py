from pathlib import Path
import json,random
from PIL import Image,ImageDraw
root=Path(__file__).resolve().parents[1]/'src/main/resources'
asset=root/'assets/xgeneration'
def file(path,data):
 p=root/path;p.parent.mkdir(parents=True,exist_ok=True);p.write_text(json.dumps(data,indent=2,ensure_ascii=False)+'\n')
def png(path,img):
 p=asset/path;p.parent.mkdir(parents=True,exist_ok=True);img.save(p)
def image(base=None):
 im=Image.new('RGBA',(16,16),base or (0,0,0,0));return im, ImageDraw.Draw(im)
def id(n): return 'xgeneration:'+n
def blockTex(n): return id('block/'+n)
def itemTex(n): return id('item/'+n)
im,d=image()
for points,c in [
 ([(3,11),(4,8),(7,7),(8,13),(5,15),(4,14)],'#24516d'),
 ([(7,11),(7,5),(10,1),(12,3),(13,8),(10,13)],'#2c637a'),
 ([(8,6),(10,2),(12,4),(11,10),(9,12)],'#74bad3'),
 ([(8,7),(10,3),(10,8),(9,11)],'#b7e8f7'),
 ([(10,3),(11,4),(10,6),(9,6)],'#e0f7ff'),
 ([(4,11),(5,9),(7,8),(6,13),(5,14)],'#55a3c4'),
 ([(11,10),(13,7),(14,8),(13,12),(11,14)],'#507fa5')]:d.polygon(points,fill=c)
png('textures/item/terrigen_crystal.png',im)
im,d=image('#333941');r=random.Random(785)
for y in range(0,16,2):
 for x in range(0,16,2):
  c=r.choice(['#31353c','#363941','#40444d','#454952','#3a3d46'])
  d.rectangle([x,y,x+1,y+1],fill=c)
for x,y in [(1,3),(9,2),(10,10),(2,11)]:
 for pts,c in [([(0,2),(1,1),(2,0),(5,1),(5,3),(3,5),(1,5)],'#263747'), ([(1,3),(2,1),(4,1),(4,3),(3,4),(2,4)],'#38748d'), ([(2,2),(3,1),(4,2),(3,3)],'#83cde5'), ([(2,2),(3,2),(3,3)],'#b7edf5')]:
  d.polygon([(x+a,y+b) for a,b in pts],fill=c)
png('textures/block/terrigen_ore.png',im)
for kind in ['front','side','nozzle','base','active','active_nozzle']:
 im,d=image('#aebec5')
 d.rectangle([1,1,14,14],fill='#d4e0e2')
 d.rectangle([2,2,13,13],fill='#c0cfd4')
 d.line((2,12,13,12),fill='#8da1ac')
 d.rectangle([0,13,15,15],fill='#303e4b')
 if kind in ('front','active'):
  d.rectangle([3,3,12,10],fill='#1c303e')
  d.rectangle([4,4,11,9],fill='#274958')
  d.rectangle([5,6,10,7],fill='#7ebbcf' if kind=='front' else '#8ceefa')
  d.point((10,5),fill='#e3faff' if kind=='active' else '#507187')
 if kind=='side':
  for y in (5,7,9): d.line((5,y,10,y),fill='#718995')
 if kind in ('nozzle','active_nozzle'):
  d.rectangle([0,0,15,15],fill='#abbcc3')
  d.rectangle([2,2,13,13],fill='#4f697b')
  d.rectangle([4,4,11,11],fill='#192f3c')
  for y in (5,7,9):
   d.line((5,y,10,y),fill='#74d8ed' if kind=='active_nozzle' else '#3a6479')
 if kind=='base':
  d.rectangle([0,0,15,15],fill='#526675')
  d.rectangle([2,2,13,13],fill='#7c929d')
 png(f'textures/block/terrigen_{kind}.png',im)
png('textures/effect/terrigen_mist.png',Image.new('RGBA',(2,2),(255,255,255,255)))
file('assets/xgeneration/blockstates/terrigen_ore.json',{'variants':{'':{'model':id('block/terrigen_ore')}}})
file('assets/xgeneration/models/block/terrigen_ore.json',{'parent':'minecraft:block/cube_all','textures':{'all':blockTex('terrigen_ore')}})
file('assets/xgeneration/models/item/terrigen_ore.json',{'parent':id('block/terrigen_ore')})
file('assets/xgeneration/models/item/terrigen_crystal.json',{'parent':'minecraft:item/generated','textures':{'layer0':itemTex('terrigen_crystal')}})
sides='north south west east up down'.split()
def cuboid(a,b,ts):
 x,y,z=map(int,a);xx,yy,zz=map(int,b);u=16-(yy-y)
 uv={'north':[x,u,xx,16],'south':[x,u,xx,16],'west':[z,u,zz,16],'east':[z,u,zz,16],'up':[x,z,xx,zz],'down':[x,z,xx,zz]}
 return {'from':a,'to':b,'faces':{k:{'texture':'#'+ts.get(k,'side'),'uv':uv[k]} for k in sides}}
variants={}
for lit in ('false','true'):
 name='terrigen_sublimator'+('_active' if lit=='true' else '')
 for i,face in enumerate(('north','east','south','west')):
  variants[f'facing={face},lit={lit}']={'model':id('block/'+name),'y':i*90}
 file(f'assets/xgeneration/models/block/{name}.json',{'textures':{
  'front':blockTex('terrigen_active' if lit=='true' else 'terrigen_front'),'side':blockTex('terrigen_side'),
  'base':blockTex('terrigen_base'),'nozzle':blockTex('terrigen_active_nozzle' if lit=='true' else 'terrigen_nozzle'),'particle':blockTex('terrigen_side')},
  'elements':[
    cuboid([0,0,0],[16,2,16],{k:'base' for k in sides}),
    {'from':[1,2,1],'to':[15,11,15],'faces':{k:{'texture':'#'+('front' if k=='north' else 'side'),'uv':[1,1,15,11]} for k in sides}},
    cuboid([3,11,3],[13,13,13],{'up':'nozzle'}),
    cuboid([4,13,4],[12,15,12],{'up':'nozzle','north':'base','south':'base','west':'base','east':'base'})
 ]})
file('assets/xgeneration/blockstates/terrigen_sublimator.json',{'variants':variants})
file('assets/xgeneration/models/item/terrigen_sublimator.json',{'parent':id('block/terrigen_sublimator'),'display':{'gui':{'rotation':[27,158,0],'scale':[.75,.75,.75]}}})
prefix='data/xgeneration/'
file(prefix+'recipes/terrigen_sublimator.json',{'type':'minecraft:crafting_shaped','pattern':['IGI','QRQ','III'],'key':{a:{'item':'minecraft:'+b} for a,b in zip('IGQR',['iron_ingot','glass','quartz','redstone'])},'result':{'item':id('terrigen_sublimator')}})
no_exp={'condition':'minecraft:survives_explosion'}
file(prefix+'loot_tables/blocks/terrigen_sublimator.json',{'type':'minecraft:block','pools':[{'rolls':1,'entries':[{'type':'minecraft:item','name':id('terrigen_sublimator')}],'conditions':[no_exp]}]})
file(prefix+'loot_tables/blocks/terrigen_ore.json',{'type':'minecraft:block','pools':[{'rolls':1,'entries':[{'type':'minecraft:alternatives','children':[{'type':'minecraft:item','name':id('terrigen_ore'),'conditions':[{'condition':'minecraft:match_tool','predicate':{'enchantments':[{'enchantment':'minecraft:silk_touch','levels':{'min':1}}]}}]}, {'type':'minecraft:item','name':id('terrigen_crystal'),'functions':[{'function':'minecraft:apply_bonus','enchantment':'minecraft:fortune','formula':'minecraft:ore_drops'},{'function':'minecraft:explosion_decay'}]}]}]}]})
deep={'predicate_type':'minecraft:tag_match','tag':'minecraft:deepslate_ore_replaceables'}
file(prefix+'worldgen/configured_feature/terrigen_ore.json',{'type':'minecraft:ore','config':{'size':6,'discard_chance_on_air_exposure':.16,'targets':[{'target':deep,'state':{'Name':id('terrigen_ore')}}]}})
file(prefix+'worldgen/placed_feature/terrigen_ore.json',{'feature':id('terrigen_ore'),'placement':[{'type':'minecraft:count','count':5},{'type':'minecraft:in_square'},{'type':'minecraft:height_range','height':{'type':'minecraft:uniform','min_inclusive':{'absolute':-54},'max_inclusive':{'absolute':-12}}},{'type':'minecraft:biome'}]})
file(prefix+'forge/biome_modifier/terrigen_ore.json',{'type':'forge:add_features','biomes':'#minecraft:is_overworld','features':id('terrigen_ore'),'step':'underground_ores'})
for tag in ('mineable/pickaxe','needs_iron_tool'):
 tagpath='data/minecraft/tags/blocks/'+tag+'.json';p=root/tagpath
 old=json.loads(p.read_text()) if p.exists() else {'replace':False,'values':[]}
 if id('terrigen_ore') not in old['values']:old['values'].append(id('terrigen_ore'))
 if tag=='mineable/pickaxe' and id('terrigen_sublimator') not in old['values']:old['values'].append(id('terrigen_sublimator'))
 file(tagpath,old)
keys=['block.xgeneration.terrigen_ore','item.xgeneration.terrigen_crystal','block.xgeneration.terrigen_sublimator','entity.xgeneration.terrigen_mist','tooltip.xgeneration.terrigen_crystal','message.xgeneration.terrigen.busy','message.xgeneration.terrigen.blocked','message.xgeneration.terrigen.awakened','message.xgeneration.terrigen.no_slot']
for locale,vals in [('zh_cn',['泰瑞根水晶矿石','泰瑞根水晶','泰瑞根升华器','泰瑞根迷雾','手持水晶右键升华器，释放泰瑞根迷雾。','升华器正在释放迷雾。','请清空升华器上方的方块。','泰瑞根觉醒：%s','没有可用的能力槽，泰瑞根觉醒没有生效。']),('en_us',['Terrigen Crystal Ore','Terrigen Crystal','Terrigen Sublimator','Terrigen Mist','Use this crystal on a Terrigen Sublimator to release its mist.','The sublimator is releasing mist.','Clear the space above the outlet.','Terrigen awakening: %s','No free power slot. Terrigen awakening did not apply.'])]:
 path=f'assets/xgeneration/lang/{locale}.json';old=json.loads((root/path).read_text());old.update(zip(keys,vals));file(path,old)
