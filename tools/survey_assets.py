"""Generate survey items and the unified surface fossil."""
from pathlib import Path
from PIL import Image,ImageDraw
import json
root=Path(__file__).resolve().parents[1]
res=root/'src/main/resources'
asset=res/'assets/xgeneration'
dat=res/'data/xgeneration'
def put(path,obj):
 path.parent.mkdir(parents=True,exist_ok=True);path.write_text(json.dumps(obj,indent=2,ensure_ascii=False)+'\n')
def png(path,im):
 path.parent.mkdir(parents=True,exist_ok=True);im.save(path)
def flat_icon(name,im):
 png(asset/'textures/item'/f'{name}.png',im)
 put(asset/'models/item'/f'{name}.json',{'parent':'minecraft:item/generated','textures':{'layer0':f'xgeneration:item/{name}'}})
im=Image.new('RGBA',(16,16));d=ImageDraw.Draw(im)
d.line((3,12,10,5),fill='#4c4142',width=4);d.line((3,12,11,4),fill='#996149',width=2)
d.rectangle((9,2,13,6),fill='#353644',outline='#6d7483');d.rectangle((10,3,12,5),fill='#68bca9')
d.point((10,3),fill='#c3ead3');d.line((2,12,4,14),fill='#775745',width=2)
flat_icon('gene_collector',im)
im=Image.new('RGBA',(16,16));d=ImageDraw.Draw(im)
d.rectangle((6,2,10,4),fill='#795039',outline='#49383a');d.rounded_rectangle((5,4,11,13),2,fill='#626d7c',outline='#3b4655')
d.rectangle((6,7,10,11),fill='#9c69be');d.point((6,5),fill='#e0d9ed');d.line((6,8,6,10),fill='#e7b3e3')
flat_icon('gene_sample',im)
profiles=('apocalypse','magneto','phoenix','xavier')
def make_fossil():
  block='mutant_fossil'
  pal=('#a19b8c','#6e6b61','#c9c1a6')
  im=Image.new('RGBA',(16,16),'#625953');d=ImageDraw.Draw(im)
  for k,(x,y,l) in enumerate([(0,1,6),(5,3,9),(0,5,3),(8,7,5),(0,10,4),(10,11,6),(3,13,7),(0,15,16),(11,5,3),(7,1,3)]):
    d.line((x,y,min(x+l,15),y),fill='#75695d' if k%2 else '#524b48')
  a,b,c=pal
  d.line([(3,10),(4,7),(6,6),(8,6),(10,7),(11,9),(12,9)],fill=b,width=3)
  d.line([(4,9),(5,7),(7,7),(9,7),(11,9)],fill=a,width=2)
  for x,y in [(5,8),(6,9),(8,8),(9,9),(10,8)]:d.line((x,y,x,y+2),fill=c)
  d.point((6,7),fill=c);d.point((8,7),fill=c)
  png(asset/'textures/block'/f'{block}.png',im)
  faces={f:{'uv':[0,0,16,16] if f in ['up','down'] else [0,13,16,16],
            'texture':'#rock',**({'cullface':'down'} if f=='down' else {})}
         for f in ('north','east','south','west','up','down')}
  put(asset/'models/block'/f'{block}.json',{'textures':{'rock':'xgeneration:block/'+block,'particle':'#rock'},
      'elements':[{'from':[0,0,0],'to':[16,3,16],'faces':faces}]})
  put(asset/'blockstates'/f'{block}.json',{'variants':{'':{'model':'xgeneration:block/'+block}}})
  put(asset/'models/item'/f'{block}.json',{'parent':'xgeneration:block/'+block,'display':{'gui':{'rotation':[62,135,0],'scale':[0.77,0.77,0.77]}}})
  put(dat/'loot_tables/blocks'/f'{block}.json',{'type':'minecraft:block','pools':[{'rolls':1,'entries':[
      {'type':'minecraft:item','name':'xgeneration:gene_sample','weight':1,'functions':[
          {'function':'minecraft:set_nbt','tag':'{XGeneSample:"xgeneration:'+name+'"}'}]}
      for name in profiles],'conditions':[{'condition':'minecraft:survives_explosion'}]}]})
  state={'Name':'xgeneration:'+block}
  put(dat/'worldgen/configured_feature'/f'{block}.json',{'type':'minecraft:simple_block','config':{'to_place':{'type':'minecraft:simple_state_provider','state':state}}})
  put(dat/'worldgen/placed_feature'/f'{block}.json',{'feature':'xgeneration:'+block,'placement':[
      {'type':'minecraft:rarity_filter','chance':6},{'type':'minecraft:in_square'},{'type':'minecraft:heightmap','heightmap':'WORLD_SURFACE_WG'},
      {'type':'minecraft:block_predicate_filter','predicate':{'type':'minecraft:all_of','predicates':[{'type':'minecraft:matching_blocks','blocks':['minecraft:air']},
        {'type':'minecraft:would_survive','state':state}]}},{'type':'minecraft:biome'}]})
make_fossil()
biomes=['plains','sunflower_plains','meadow','forest','flower_forest','birch_forest','old_growth_birch_forest','taiga','old_growth_pine_taiga','snowy_plains','savanna','savanna_plateau','windswept_hills','cherry_grove','dark_forest','sparse_jungle','desert','badlands','wooded_badlands','grove']
put(dat/'tags/worldgen/biome/survey_land.json',{'replace':False,'values':['minecraft:'+b for b in biomes]})
put(dat/'forge/biome_modifier/buried_samples.json',{'type':'forge:add_features','biomes':'#xgeneration:survey_land',
     'features':['xgeneration:mutant_fossil'],'step':'top_layer_modification'})
put(dat/'recipes/gene_collector.json',{'type':'minecraft:crafting_shaped','pattern':[' G ','CQC',' C '],
    'key':{'G':{'item':'minecraft:glass'},'Q':{'item':'minecraft:amethyst_shard'},'C':{'item':'minecraft:copper_ingot'}},
    'result':{'item':'xgeneration:gene_collector'}})
for locale in ('en_us','zh_cn'):
 p=asset/'lang'/f'{locale}.json';lang=json.loads(p.read_text());zh=locale=='zh_cn'
 lang['item.xgeneration.gene_collector']='基因样本获取器' if zh else 'Gene Sample Collector'
 lang['item.xgeneration.gene_sample']='基因样本' if zh else 'Gene Sample'
 lang['item.xgeneration.gene_sample.profile']='%s的基因样本' if zh else 'Gene Sample: %s'
 lang['gui.xgeneration.select_gene']='选择插槽；样本和材料从背包取用' if zh else 'Select a bay; sample and materials come from inventory.'
 lang['gui.xgeneration.ingredients']='2×%s、1×%s' if zh else '2 %s + 1 %s'
 lang['gui.xgeneration.single_gene']='应用后存储器清空，可再次使用。' if zh else 'Applying a gene empties its storage for reuse.'
 lang['message.xgeneration.genetics.surveyed']='获得 %s 的基因样本。' if zh else 'Collected %s gene sample.'
 lang['message.xgeneration.genetics.crafted']='已写入 %s 的基因。' if zh else 'Encoded %s gene.'
 lang['message.xgeneration.genetics.missing']='材料不足，或样本与所选基因不匹配。' if zh else 'Missing ingredients, or the gene sample does not match.'
 lang['block.xgeneration.mutant_fossil']='远古变种人化石' if zh else 'Ancient Mutant Fossil'
 put(p,lang)
