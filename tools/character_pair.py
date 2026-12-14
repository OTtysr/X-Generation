from pathlib import Path
import json, random
from PIL import Image, ImageDraw, ImageColor

# Coordinates use Blockbench Y-up, front at negative Z.
blue='186490'
red='902031'
silver='9ea6b4'
white='d3d9e3'
gold='e7ac47'
black='232434'
metal='676d7d'
skin='d19c79'
def rgb(c,k=0):
    return tuple(max(0,min(255,v+k)) for v in ImageColor.getrgb('#'+c))

def paint(w,h,c,style):
    im=Image.new('RGBA',(w,h))
    for y in range(h):
        for x in range(w):
            k=random.choice([-7,-3,0,3,6])+ (6 if y<h*.4 else -4)
            if style=='hair':
                k+=(-16,2,13,-4,7,-9)[(x+y//4)%6]+(9 if y==1 else 0)
            if c in (metal,white,silver,gold):
                k+= (0,8,16,3,-6,-12)[x*6//w]
            if x==0 or x==w-1:k-=12
            if y==0:k+=10
            if y==h-1:k-=19
            im.putpixel((x,y),rgb(c,k))
    d=ImageDraw.Draw(im)
    def rect(x,y,r,b,col):d.rectangle((x,y,r,b),rgb(col))
    def line(points,col):d.line(points,rgb(col))
    if style=='face':
        for x in range(8):
            for y in range(8):
                edge=min(x,7-x)
                k=[-24,-9,2,7][edge]+[0,0,0,-4,-7,2,0,-13][y]
                im.putpixel((x,y),rgb(c,k+random.randrange(-5,6)))
        for x in (1,2,5,6):
            if myst:
                rect(x,4,x,4,'24182a' if x in (2,5) else '271927')
                rect(x,5,x,5,'efaa28' if x in (1,6) else 'ffdf62')
            else:
                rect(x,4,x,4,'986953')
                rect(x,5,x,5,'e5d8c9' if x in (1,6) else '526070')
        rect(3,7,4,7,'793046' if myst else 'a67058')
    if style=='skull' and w>=4:
        for x in (1,w-3):rect(x,h//2-1,x+1,h//2,'512c27')
        rect(w//2,h-2,w//2,h-2,'865021')
    if style=='lens':
        line([(0,h-2),(h-2,0)],'a6e7f1')
        line([(2,h-1),(h+1,0)],'6393a7')
    if style=='tee':
        rect(1,3,w-2,4,'b3594a')
        for x in (3,6):rect(x,3,x,4,black)
        rect(1,6,w-2,h-3,'375468')
        line([(2,h-4),(w-3,7),(3,10),(w-4,h-4)],'cb7958')
    if style=='deck':
        rect(1,1,w-2,3,'182839')
        rect(2,2,3,2,'8cdce6')
        for x in range(1,w-1,2):rect(x,h-3,x,h-2,'d1d5df')
    if style=='seam':
        line([(1,1),(w//2,h//3),(w-2,1)],'434957')
        rect(1,h-3,w-2,h-3,'aaaab3')
    return im

# Each row is one native skin pixel. Dots expose the darker underpainting.
FRONT = (
    ["23521432","354..553","43....34","3......5",".3.....4","2.......","4......3","3......2"],
    ["23345432",".3455432","2454..23","34.....2","3......3",".......2","........","........"])
SIDE = (
    ["234..243","453.3454","54.354.3","3.354..2",".243.234","23..3454","34.24..3","2..32.23"],
    ["22234432",".3454..3","454..345","4..3454.","..354..3","23...23.","2....2..","........"])
BACK = (
    ["234..342","453.2345","54.34543","3.354..2",".243.234","23..3454","34.24..3","2..32.23"],
    ["23222342","454..453","3453454.","..454.23","34..3454","23.345.3",".23..23.","..2..2.."])
TOP = (
    ["243..342","354.2435","43.23454","2.34.34.","342..243","45.2.354","54.2.453","3.2..342"],
    ["23..2432","3454..34",".345543.","..344554","234..345","34543..3","..34543.","23..3454"])
PALETTE=(["440f24","651329","87192b","a52334","c8393d","e96250"],
         ["42465b","595e75","747d95","959eb3","b6bfd1","dbe2ec"])

def head_pixels(side,outer):
    i=int(not myst)
    palette=PALETTE[i]
    im=Image.new('RGBA',(8,8)) if outer else paint(8,8,blue if myst else skin,'face' if side=='north' else '')
    mask=dict(north=FRONT,south=BACK,up=TOP,east=SIDE,west=SIDE)[side][i] if side!='down' else None
    for y in range(8):
        for x in range(8):
            j=7-x if side=='west' else x
            if side=='down':
                if (myst and j in (0,7)) or (y==0 and (myst or j in (2,5))):
                    im.putpixel((x,y),rgb(palette[1]))
                continue
            if outer:
                key=mask[y][j]
                if key!='.':im.putpixel((x,y),rgb(palette[int(key)]))
                elif (side=='up' and (y in (0,7) or j in (0,7))) or (side in ('east','west','south') and y==0):im.putpixel((x,y),rgb(palette[2]))
                continue
            depth=8
            if side=='north':depth=([8,4,3,2,2,3,4,8] if myst else [6,4,3,3,2,2,3,6])[j]
            elif not myst and side in ('east','west'):depth=[6,6,5,5,6,6,7,7][j]
            elif not myst and side=='south':depth=[6,7,8,7,7,8,7,6][j]
            if y<depth:
                k=(j+y//2)%4
                level=(1,2,3,2)[k] if y<depth-1 else (0,1,2,1)[k]
                im.putpixel((x,y),rgb(palette[level]))
    return im

def player_skin():
    png=Image.new('RGBA',(64,64))
    slim=3 if myst else 4
    parts=[('head',8,8,8,(0,0),(32,0)),('body',8,12,4,(16,16),(16,32)),
           ('arm',slim,12,4,(40,16),(40,32)),('arm',slim,12,4,(32,48),(48,48)),
           ('leg',4,12,4,(0,16),(0,32)),('leg',4,12,4,(16,48),(0,48))]
    for part,w,h,d,base,coat in parts:
        for outer,(u0,v0) in enumerate((base,coat)):
            for side,u1,v1,width,height in [('up',d,0,w,d),('down',d+w,0,w,d),('east',0,d,d,h),
                    ('north',d,d,w,h),('west',d+w,d,d,h),('south',d*2+w,d,w,h)]:
                tile=Image.new('RGBA',(width,height))
                front=side=='north'
                back=side=='south'
                for y in range(height):
                    r=0 if side=='up' else 11 if side=='down' else y
                    for x in range(width):
                        c=None
                        if part=='head':continue
                        if part=='body':
                            edge=min(x,7-x) if front or back else 0
                            if myst:
                                if not outer:c=white if r<6 or edge>=2 else blue
                                elif r==0:c=black
                                elif r==10+(front and edge>=2):c=gold if x%2 else 'b57b33'
                                elif back and r<[4,6,7,5,6,8,7,5][x]:c=PALETTE[0][1+(x+r//3)%4]
                                elif front and x in (0,1) and r<5-x:c=red
                                elif edge==2 and r>=6:c='aebaca'
                            else:
                                if not outer:
                                    c=black if front else metal
                                    if front and 2<=x<=5 and 3<=r<=8:c='a45440' if (x+r)%4==0 else '324658'
                                elif r>=10:c=silver if front and edge==3 else black
                                elif front and edge<2:c=silver if edge==1 else metal
                                elif back and r==min(x,7-x)+1:c='464b5e'
                        elif part=='arm':
                            if not outer:c=(blue if r<5 or r==11 else white) if myst else (skin if r==11 else metal)
                            elif r in (5,10) and myst:c=white
                            elif not myst and r in (0,1,6,10):c=silver if r<=1 else black
                        else:
                            if not outer:c=(blue if r<4 else white) if myst else black
                            elif r in (4,5,10,11):c=('a8b5c7' if r==11 else white) if myst else ('b0b9c8' if r==11 or front and r==10 else '34374a')
                        if c:
                            tile.putpixel((x,y),rgb(c,random.randrange(-6,7)+(-12 if x==0 else 5 if x==1 else 0)))
                if part=='head':
                    tile=head_pixels(side,outer)
                    if outer and myst and front:
                        tile.putpixel((3,1),rgb(gold))
                    if outer and not myst:
                        draw=ImageDraw.Draw(tile)
                        if front:
                            draw.rectangle((0,0,7,1),rgb(black))
                            for x in [1,5]:
                                draw.rectangle((x,0,x+1,1),rgb('33596b'))
                                draw.point((x,0),rgb('95c8d0'))
                        elif side in ('east','west','south'):
                            draw.line((0,1,7,1),rgb(black))
                            if not back:
                                draw.rectangle((3,4,5,6),rgb(black))
                                draw.point((4,5),rgb(silver))
                if not outer:assert tile.getchannel('A').getextrema()==(255,255)
                png.paste(tile,(u0+u1,v0+v1))
    png.save(out/('Slim.png' if myst else 'Classic.png'))

def bone(name,pivot,parent='body'):
    bones.append([name,pivot,parent])
    return name

def box(b,n,x,y,z,w,h,t,c,style='',rot=0):
    global u,v,row
    faces={}
    for side,a,l in [('north',w,h),('south',w,h),('east',t,h),('west',t,h),('up',w,t),('down',w,t)]:
        scale=4 if style=='skull' and side=='north' else 2 if style in ('deck','tee','lens') else 1
        a,l=max(1,round(a*scale)),max(1,round(l*scale))
        if style=='cap':a=l=8
        if u+a>256:u,v,row=0,v+row+1,0
        assert v+l<=256
        if style in ('face','cap'):
            tile=head_pixels(side,style=='cap')
        else:
            tile=paint(a,l,c,style if side=='north' or style=='hair' or (style=='seam' and side=='south') else '')
        atlas.paste(tile,(u,v))
        faces[side]=[u,v,u+a,v+l]
        u+=a+1
        row=max(row,l)
    cubes.append(dict(bone=b,name=f"{n}_{len(cubes)}",origin=[x,y,z],rotation=[0,0,rot],
        **{'from':[x-w/2,y-h/2,z-t/2],'to':[x+w/2,y+h/2,z+t/2]},faces=faces))

for myst in (True,False):
    name='Mystique' if myst else 'Quicksilver'
    random.seed(name)
    atlas=Image.new('RGBA',(256,256))
    bones,cubes=[],[]
    u=v=row=0
    body=bone('body',[0,12,0],None)
    head=bone('head',[0,24,0])
    hair=red if myst else silver
    box(head,'face',0,28,0,8,8,8,blue if myst else skin,'face')
    box(bone('hair_outer',[0,28,0],head),'hair layer',0,28,0,8.94,8.94,8.94,hair,'cap')
    if myst:
        box(head,'forehead charm',0,30.36,-4.61,1,1,.28,gold,'skull')
        locks=bone('long_hair',[0,24,3])
        box(locks,'underlayer',0,21.6,3,8,5,1.6,'681329','hair')
        for j,length in enumerate([4,6,7,5,6,8,7,5]):
            x=j-3.5
            box(locks,'wave',x,24-length/2,3.91,1,length,.79,('992037','b22c36','86172c','a32732')[j%4],'hair')
        box(locks,'side lock',3,22.3,-2.68,2,3.6,1.05,red,'hair')
        box(locks,'curl',3.51,21.5,-3.12,1,3,.54,'b12a36','hair')
        box(locks,'end',2.53,20,-2.72,1,1.25,.85,'711832')
        box(body,'suit',0,18,0,7.5,12,4,blue)
        box(body,'tunic',0,20.97,0,7.68,6,4.12,white)
        box(body,'panel',0,16.2,0,4.65,7.9,4.24,white)
        for s in (-1,1):
            box(body,'waist seam',s*2.32,16.7,-2.14,.32,6.7,.16,'99a7b9')
        box(body,'neckband',0,23.65,0,5.7,.65,4.3,black)
        box(body,'belt',0,12.75,0,7.95,.7,4.55,gold)
        for i in range(-2,3):
            box(body,'skull',1.48*i,12.1+abs(i)*.35,-2.45,1.9 if not i else 1.27,1.95 if not i else 1.32,.82,gold,'skull')
        box(body,'train',0,9.45,2.54,5.5,7.4,.56,white)
    else:
        g=bone('goggles',[0,31,0],head)
        box(g,'rear band',0,31,4.5,9.1,.88,.24,black)
        box(g,'bridge',0,31.12,-4.52,7.9,.65,.48,black)
        for s in (-1,1):
            box(g,'strap',4.49*s,31,0,.27,.88,9.24,black)
            box(g,'rim',2*s,31,-4.74,3.28,2.2,.8,black)
            box(g,'chrome',2*s,31,-5.16,2.83,1.75,.21,silver)
            box(g,'glass',2*s,31,-5.31,2.46,1.44,.21,'254255','lens')
            for k,c in enumerate([black,metal,black]):
                box(head,'earpiece',s*(4.46+k*.36),26.9,.1,.5,2.95-k*.71,2.95-k*.71,c)
        box(body,'jacket',0,18,0,8,12,4.3,metal,'seam')
        box(body,'shirt',0,18,-2.18,4.75,11.96,.2,black,'tee')
        for s in (-1,1):
            box(body,'zip',2.3*s,17,-2.39,.34,9,.23,silver)
            box(body,'collar',2.9*s,22.6,-2.38,2,2.8,.65,silver)
            box(body,'lapel',2.32*s,20.65,-2.48,1.3,1.4,.5,'818999')
        box(body,'belt',0,12.76,0,8.28,1.46,4.88,black)
        box(body,'buckle',0,12.76,-2.51,1.85,1.24,.35,silver)
        box(body,'walkman',3.13,12.96,-2.86,3,3.75,1.41,'525867','deck')
    for s,side in [(-1,'left'),(1,'right')]:
        a=5.45 if myst else 6.08
        w=3 if myst else 3.92
        arm=bone(side+'Arm',[s*a,22,0])
        fore=bone(side+'Forearm',[s*a,18,0],arm)
        leg=bone(side+'Leg',[s*2,12,0],None)
        shin=bone(side+'Shin',[s*2,6,0],leg)
        box(arm,'shoulder',s*a,21,0,w,6,4,blue if myst else metal)
        box(fore,'sleeve',s*a,15.67,0,w,4.66,4,white if myst else metal)
        box(fore,'hand',s*a,12.67,0,w-.12,1.34,3.87,blue if myst else skin)
        if not myst:
            box(arm,'shoulder zip',s*a,22.37,-2.04,3,.33,.17,'494951')
            box(arm,'zip tab',s*(a+.9),22.15,-2.17,.4,.69,.22,silver)
        box(arm,'trim',s*a,18.72 if myst else 23.5,0,w+.16,1.4 if myst else .62,4.16,white if myst else silver)
        box(fore,'cuff',s*a,13.63,0,w+.18,.95,4.18,white if myst else black)
        box(leg,'thigh',s*2,9,0,3.8,6,3.88,blue if myst else black)
        box(leg,'boot top',s*2,7.1,0,3.96,2.2,4.09,white if myst else '323344')
        box(shin,'calf',s*2,3.62,0,3.85,4.76,4,white if myst else black)
        box(shin,'shoe',s*2,1.08,-.48,3.96,1.6,5,white if myst else '3c4050')
        box(shin,'sole',s*2,.21,-.48,3.98,.42,5.06,'97a2b8' if myst else silver)
        if not myst:
            for y in (1.22,1.69):
                box(shin,'laces',s*2,y,-3,2.2,.23,.14,white)
    out=Path('art/characters')/name.lower()
    out.mkdir(exist_ok=True)
    player_skin()
    atlas.save(out/(name+'.png'))
    Path('build').mkdir(exist_ok=True)
    Path('build/'+name+'.json').write_text(json.dumps([bones,cubes]))
