from pathlib import Path
import json
rt=Path('src/main/resources'); ns=rt/'data/xgeneration'
def j(rel,value):
 p=rt/rel;p.parent.mkdir(parents=True,exist_ok=True);p.write_text(json.dumps(value,ensure_ascii=False,indent=2)+'\n')
def load(rel):return json.loads((rt/rel).read_text())
keys=['wave','pressure','spirit','arena','lock','domain']
names=['脑波震荡','脑波压制','意识脱离','角斗场','锁定','Your minds are mine!']
descs=['发射一道穿透敌人的环形精神冲击波，并将敌人击飞。','持续 4 秒对准星目标施加精神伤害。','10 秒隐身、无敌、高速飞行和穿墙，期间无法攻击或交互。','双方进入黑白星界 10 秒，仅允许伤害技能。','无限时长锁定并面向目标；再次按键取消。','半径 18 格、持续 4 秒。高频伤害和 90% 减速。累计进入 2 秒且生命低于 30% 时斩杀。']
en=['Cerebral Shockwave','Cerebral Suppression','Astral Projection','Astral Arena','Mind Lock','Your minds are mine!']
eng=['Send a piercing psychic shockwave that launches enemies.','Pressure a single target for four seconds.','For ten seconds: invisible, invulnerable, fast flight and phasing. Actions are disabled.','Enter a monochrome arena for ten seconds. Only damage abilities work.','Face a target and guarantee your targeted hits. Press again to cancel.','An 18-block domain lasting four seconds: frequent damage and 90% slow. Executes foes below 30% after two seconds inside.']
power={'name':{'translate':'suit.xgeneration.xavier'},'icon':{'type':'palladium:texture','texture':'xgeneration:textures/gui/xavier_portrait.png'},'primary_color':'#39466d','secondary_color':'#be9250','abilities':{}}
for i,k in enumerate(keys):
 power['abilities'][k]={'type':'xgeneration:xavier_power','slot':i,'title':{'translate':f'ability.xgeneration.xavier_{k}'},'description':{'translate':f'ability.xgeneration.xavier_{k}.desc'},'icon':{'type':'xgeneration:phoenix_cooldown','base':'minecraft:'+['echo_shard','amethyst_shard','phantom_membrane','ender_eye','spyglass','nether_star'][i]},'list_index':i,'conditions':{'enabling':[{'type':'palladium:action','cooldown':0,'key_type':'key_bind'}]}}
j('data/xgeneration/palladium/powers/xavier.json',power)
dim={'ultrawarm':False,'natural':False,'piglin_safe':False,'respawn_anchor_works':False,'bed_works':False,'has_raids':False,'has_skylight':False,'has_ceiling':False,'coordinate_scale':1.0,'ambient_light':0.70,'fixed_time':18000,'min_y':0,'height':256,'logical_height':256,'infiniburn':'#minecraft:infiniburn_end','effects':'xgeneration:astral_arena','monster_spawn_light_level':0,'monster_spawn_block_light_limit':0}
j('data/xgeneration/dimension_type/astral_arena.json',dim)
j('data/xgeneration/dimension/astral_arena.json',{'type':'xgeneration:astral_arena','generator':{'type':'minecraft:flat','settings':{'biome':'minecraft:the_void','features':False,'lakes':False,'layers':[{'height':1,'block':'minecraft:bedrock'}],'structure_overrides':[]}}})
j('data/xgeneration/damage_type/mental_damage.json',{'message_id':'xgeneration.mental_damage','scaling':'never','exhaustion':.1,'effects':'hurt'})
for k in ('bypasses_cooldown','bypasses_armor','bypasses_shield'):
 p=f'data/minecraft/tags/damage_type/{k}.json';v=load(p) if (rt/p).exists() else {'replace':False,'values':[]}
 if 'xgeneration:mental_damage' not in v['values']:v['values'].append('xgeneration:mental_damage')
 j(p,v)
for lang,display,ss,dd in [('zh_cn','X 教授',names,descs),('en_us','Professor X',en,eng)]:
 zh=lang=='zh_cn';p=f'assets/xgeneration/lang/{lang}.json';d=load(p);d['suit.xgeneration.xavier']=display
 d['death.attack.xgeneration.mental_damage']='%1$s 的意识被击碎了' if zh else '%1$s succumbed to a psychic assault'
 d['death.attack.xgeneration.mental_damage.player']='%1$s 的意识被 %2$s 击碎了' if zh else "%1$s's mind was shattered by %2$s"
 for k,n,desc in zip(keys,ss,dd):d[f'ability.xgeneration.xavier_{k}']=n;d[f'ability.xgeneration.xavier_{k}.desc']=desc
 for k,v in zip(['no_target','no_arena','arena','unlocked','locked','spirit'],['没有锁定到目标','无法开启角斗场','星界角斗场 · %s 秒','解除锁定','已锁定 %s','意识脱离 · %s 秒'] if zh else ['No target in sight','Cannot open the arena','Astral Arena · %s seconds','Target released','Locked to %s','Astral projection · %s seconds']):d['message.xgeneration.xavier.'+k]=v
 j(p,d)
