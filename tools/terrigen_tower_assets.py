from pathlib import Path
from PIL import Image,ImageDraw
import itertools,json
r=Path(__file__).resolve().parents[1]/'src/main/resources/assets/xgeneration'
def out(path,val):
 p=r/path;p.write_text(json.dumps(val,ensure_ascii=False,indent=2)+'\n')
def tex(name,base,paint):
 im=Image.new('RGBA',(16,16),base);d=ImageDraw.Draw(im);paint(d);im.save(r/f'textures/block/terrigen_tower_{name}.png')
def ceramic(d):
 d.rectangle((1,1,14,14),'#deeaeb');d.rectangle((2,2,13,13),'#c7d7dc')
 d.line((2,13,13,13),fill='#9dafb8');d.line((3,2,12,2),fill='#edf4f3')
 for x,y in [(3,4),(12,4),(3,11),(12,11)]:d.point((x,y),fill='#a1b7bf')
def graphite(d):
 d.rectangle((1,1,14,14),'#30495b');d.rectangle((2,2,13,13),'#253742')
 d.line((1,1,14,1),fill='#546676')
 for x in (4,8,12):d.line((x,7,x,11),fill='#355163')
def dock(d):
 # Pixel-sized slot: 8x4 graphic sits in the centre of the texture.
 d.rectangle((0,0,15,15),fill='#223442')
 d.rectangle((4,6,11,9),fill='#132b3a')
 d.rectangle((5,7,10,8),fill='#2e5569')
 d.line((5,9,10,9),fill='#658c9c')
tex('shell','#a6bac4',ceramic);tex('carbon','#20303c',graphite);tex('dock','#263d4b',dock)
for n,c in [('idle','#376480'),('charge','#87e6f3'),('vent','#c0f6f9')]:
 def signal(d,c=c):
  d.rectangle((0,0,15,15),'#224555');d.rectangle((2,2,13,13),c)
  d.line((3,3,12,3),fill='#d7faff' if c!='#376480' else '#658da0')
 tex(n,'#284653',signal)
def glass(d):
 d.rectangle((0,0,15,15),fill=(78,148,179,45))
tex('glass',(78,148,179,45),glass)

faces='north south east west up down'.split()
def cube(n,a,b,tex='shell',detail=None,keep=faces):
 dx,dy,dz=(b[i]-a[i] for i in range(3))
 columns={'north':(dx,dy),'south':(dx,dy),'east':(dz,dy),'west':(dz,dy),'up':(dx,dz),'down':(dx,dz)}
 f={}
 for d in keep:
  t=detail.get(d,tex) if detail else tex
  w,h=columns[d]
  u,v=(16-w)*.5,(16-h)*.5
  # Keep a common physical texel density; crop excess atlas, never scale a square patch onto a thin face.
  f[d]={'texture':'#'+t,'uv':[round(u,4),round(v,4),round(u+w,4),round(v+h,4)]}
 return {'name':n,'from':a,'to':b,'faces':f}

solid=[
 cube('Iso feet',(1,0,1),(15,1,15),'carbon'),
 cube('Plinth lower',(2,1,2),(14,2,14),'shell'),
 cube('Recessed input housing',(2,2,2),(14,7,14),'shell',{'north':'dock','up':'carbon'}),
 cube('Port outer lip',(4,3,1.5),(12,6.8,2),'carbon',{'north':'dock'}),
 cube('Slot notch',(5,3.2,1.15),(11,4.2,1.5),'signal'),
 cube('Operator indicator',(11.9,5.3,1.4),(13.1,6.35,2),'signal'),
 cube('Input deck',(1.7,7,1.7),(14.3,8.5,14.3),'shell'),
 cube('Chamber gasket',(3,8.5,3),(13,9.2,13),'carbon'),
 cube('Activation plate',(4,9.2,4),(12,9.45,12),'carbon',{'up':'dock'}),
 cube('Chamber rear heat exchanger',(5,9.2,11.6),(11,19.9,12.7),'carbon'),
 cube('Inner field strip left',(3.9,10,11.1),(4.42,19.35,11.4),'signal'),
 cube('Inner field strip right',(11.58,10,11.1),(12.1,19.35,11.4),'signal'),
 cube('Ceiling gasket',(3,19.9,3),(13,20.7,13),'carbon'),
 cube('Pressure lid',(2.5,20.7,2.5),(13.5,22.1,13.5),'shell',{'up':'carbon'}),
 cube('Cap shoulder',(3.4,22.1,3.4),(12.6,23.35,12.6),'shell'),
 cube('Exhaust collar',(4.7,23.35,4.7),(11.3,24.05,11.3),'carbon')]
for x,z in ((3,3),(3,11.55),(11.55,3),(11.55,11.55)):
 solid.append(cube('Reinforced glass upright',(x,9.2,z),(x+1.45,19.9,z+1.45),'shell'))
for name,a,b in [('north',(5,24.05,5),(11,26,6)),('south',(5,24.05,10),(11,26,11)),
 ('east',(10,24.05,6),(11,26,10)),('west',(5,24.05,6),(6,26,10))]:
 solid.append(cube('Collimated vent '+name,a,b,'carbon',{'up':'signal'}))
solid.append(cube('Blue exhaust baffle',(6,23.95,6),(10,24,10),'signal'))
panes=[
 cube('Front pane',(4.45,9.2,3.58),(11.55,19.9,3.73),'glass',keep=['north','south']),
 cube('Rear pane',(4.45,9.2,12.27),(11.55,19.9,12.42),'glass',keep=['north','south']),
 cube('Left pane',(3.58,9.2,4.45),(3.73,19.9,11.55),'glass',keep=['west','east']),
 cube('Right pane',(12.27,9.2,4.45),(12.42,19.9,11.55),'glass',keep=['west','east'])]
def texpath(n):return 'xgeneration:block/terrigen_tower_'+n
states={}
for active,phase,upper in itertools.product((False,True),range(3),(False,True)):
 name='terrigen_tower_'+(['idle','charge','vent'][phase] if not upper else 'upper')
 for i,facing in enumerate(('north','east','south','west')):
  states[f'facing={facing},lit={str(active).lower()},phase={phase},upper={str(upper).lower()}']={'model':'xgeneration:block/'+name,'y':i*90}
out('blockstates/terrigen_sublimator.json',{'variants':states})
for phase in ('idle','charge','vent'):
 shell={'textures':{k:texpath(k) for k in ('shell','carbon','dock')},'elements':solid,'render_type':'minecraft:solid','ambientocclusion':False}
 shell['textures'].update(signal=texpath(phase),particle=texpath('shell'))
 clear={'textures':{'glass':texpath('glass'),'particle':texpath('shell')},'elements':panes,'render_type':'minecraft:translucent','ambientocclusion':False}
 out('models/block/terrigen_tower_'+phase+'.json',{'loader':'forge:composite','textures':{'particle':texpath('shell')},
   'children':{'body':shell,'window':clear},'item_render_order':['body','window']})
out('models/block/terrigen_tower_upper.json',{'textures':{'particle':texpath('shell')},'elements':[]})
def tr(r,t,s):return {'rotation':r,'translation':t,'scale':[s]*3}
out('models/item/terrigen_sublimator.json',{'parent':'xgeneration:block/terrigen_tower_idle','display':{
 'gui':tr([18,153,0],[0,-1.6,0],.57),'ground':tr([0,0,0],[0,3,0],.26),'fixed':tr([0,180,0],[0,-2,0],.53),
 'thirdperson_righthand':tr([17,142,0],[0,1,1],.35),'firstperson_righthand':tr([0,153,0],[1,1,0],.35)}})
for n in ('terrigen_sublimator','terrigen_sublimator_active'):
 (r/f'models/block/{n}.json').unlink(missing_ok=True)
for n in ('front','side','nozzle','base','active','active_nozzle'):
 (r/f'textures/block/terrigen_{n}.png').unlink(missing_ok=True)
