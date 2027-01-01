"""Author Captain America's R15 actions. Run with Python 3.11+, then SDK 'r6' and 'action library index'.

Each key: tick, hip pitch/yaw/bank, shield arm, free arm, shield tilt,
foot pitches + spread, first-person grip (model px right/up/forward + pitch/yaw/roll),
optional hip shift in R6 space. Angles are in degrees. Bone orientations below are
model-space art direction, converted to bind-relative quaternions when publishing.
"""
import json
import math
from pathlib import Path

RES = Path(__file__).resolve().parents[1] / "src/main/resources"
DATA = RES / "data/xgeneration"
ASSETS = RES / "assets/xgeneration/r6"
SIDE = (0, 90, 0)
READY = ((0, 6, 0), (-19, 12, 6), (-14, -8, -5), SIDE, (-6, 7, 6), (9.45, -6.1, 15.3, *SIDE))
# Star points up in model space (-Y) and camera space (+Y).
FLAT = (-90, 0, 0)
AIM_VIEW = (13.8, -4.7, 19.6, 90, 0, 0)
LOAD = ((0, 38, 0), (32, 0, 90), (-71, -8, -9), FLAT, (14, -18, 8), AIM_VIEW)
RELEASE = ((0, -47, 0), (-69, 0, 90), (19, -10, -10), FLAT, (-19, 22, 9), (8, -4.2, 22, 90, 0, 0), (0, 0, -1))
BLOCK = ((10, -18, 1), (-69, -22, -2), (-53, 20, -3), (-5, -4, -9), (-16, 15, 8), (4.2, -8.6, 16.2, -11, 26, -8))
OPEN = ((7, -8, 1), (-42, 8, 6), (-28, -9, -6), (0, 28, 5), (-8, 10, 8), (7.3, -6.3, 14.7, 13, 39, -8))
# The view grip is a separate authored framing of the same action, never a world hitbox.
ACTIONS = {
    "ready": [
        (0, *READY),
        (20, (3, 7, -1), (-21, 12, 6), (-15, -8, -5), SIDE, READY[4], (9.35, -5.92, 15.4, *SIDE)),
        (40, *READY)],
    "windup": [
        (0, *READY),
        (2, (0, 18, 0), (0, 0, 52), (-35, -9, -7), (-8, 80, 0), (3,-6,6), (10.4,-5.5,15,8,80,0)),
        (3.5, (0, 28, 0), (16, 0, 88), (-53, -7, -8), (-44, 57, 0), (10,-12,7), (12.8,-5,18.2,44,57,0)),
        (5, (0, 36, 0), (30, 0, 90), (-68, -9, -9), FLAT, (13,-17,8), (13.7,-4.8,19.5,90,0,0)),
        (6, *LOAD)],
    # Cut down across the reticle, carry the edge past contact, keep the shoulder loaded for the return.
    "cut": [
        (0, *READY),
        (1, (6, 22, 4), (-88, 48, 4), (-42, 5, -8), (29, 46, -16), (6, -7, 8), (10, -1, 14, 30, 48, -12)),
        (2, (8, 6, 0), (-98, 10, 1), (-21, -3, -11), (37, 14, -23), (-5, 7, 8), (6, 1.6, 16.6, 33, 14, -18)),
        (3, (13, -18, -6), (-80, -31, -1), (19, -9, -9), (34, -10, -27), (-16, 18, 8), (-1, -1.6, 18, 31, -8, -25), (0, 0, -1)),
        (4.5, (15, -34, -9), (-57, -64, 0), (36, -6, -14), (29, -39, -32), (-20, 20, 9), (-9.4, -5.7, 14, 47, -32, -35)),
        (6, (12, -29, -7), (-62, -60, 0), (18, 0, -13), (49, -30, -23), (-17, 19, 8), (-7.7, -5.8, 14, 50, -35, -29)),
        (8, (8, -9, -3), (-45, -16, -7), (-13, 5, -6), (10, -9, -11), (-10, 10, 8), (0.6, -8.2, 14.3, 20, 4, -22)),
        (11, *READY)],
    "reverse": [
        (0, (12, -29, -7), (-62, -60, 0), (18, 0, -13), (49, -30, -23), (-17, 19, 8), (-7.7, -5.8, 14, 50, -35, -29)),
        (1.5, (13, -34, -4), (-64, -68, -4), (25, -18, -9), (37, -13, 21), (-20, 20, 9), (-10.4, -4.4, 14, 37, -11, 23)),
        (3, (8, -3, 5), (-81, -26, 0), (-12, -14, -10), (31, 12, 22), (-5, 8, 8), (0, -1.8, 18.8, 31, 8, 16), (0, 0, -1.2)),
        (4.5, (4, 23, 8), (-99, 38, 1), (-57, 18, -6), (26, 38, 28), (12, -19, 10), (9.6, .4, 14.5, 26, 38, 23)),
        (6, (3, 30, 4), (-89, 60, 0), (-60, 12, -6), (46, 50, 38), (14, -16, 10), (10, -1.5, 13.6, 37, 46, 20)),
        (8, (5, 18, 1), (-55, 30, 6), (-34, 6, -6), (9, 59, 15), (7, -9, 8), (8.2, -5, 14, 22, 46, -2)),
        (11, *READY)],
    # Square up the face, load onto the back foot, then plant and drive forward with both shoulders.
    "bash": [
        (0, (5, 23, 4), (-72, 38, 1), (-44, 4, -6), (27, 45, 17), (11, -14, 10), (9, -3, 14, 26, 36, 13)),
        (2, (1, 16, 0), (-51, -8, 0), (-51, 21, 0), (-10, 12, -10), (20, -21, 10), (4.2, -7, 11.9, -14, 19, -13), (0, .3, 1)),
        (3, (8, -2, 0), (-70, -21, 0), (-61, 20, 0), (0, 0, -3), (-4, 7, 9), (2.6, -5, 14, -4, 7, -6)),
        (4, (19, -24, -3), (-86, -29, 0), (-76, 16, -4), (0, -2, -6), (-23, 25, 10), (0, -1.4, 22.4, 2, 0, -5), (0, 0, -2.4)),
        (5, (18, -22, -3), (-81, -24, 0), (-69, 19, -5), (3, -2, -4), (-22, 25, 10), (.4, -2.5, 21.1, 6, 2, -7), (0, 0, -2)),
        (7, (12, -13, 1), (-62, -20, 0), (-44, 9, -5), (-11, 6, 3), (-17, 15, 7), (2.7, -6.9, 14, -14, 10, 4)),
        (10, (6, 4, 1), (-36, 4, 7), (-19, -5, -6), (-13, 39, 9), (-10, 8, 6), (6.2, -7, 13.8, 4, 37, -12)),
        (13, *READY)],
    "aim": [
        (0, *LOAD),
        (16, (0, 39, 0), (33, 0, 90), (-72, -8, -9), FLAT, LOAD[4], (13.9, -4.6, 19.6, 90, 0, 0)),
        (32, *LOAD)],
    "cast": [
        (0, *LOAD),
        (1, (0, 13, 0), (7, 0, 90), (-58, -11, -10), FLAT, (11,-15,8), (14.2,-4.6,19.7,90,0,0)),
        (2, (0, -29, 0), (-36, 0, 90), (-26, -9, -9), FLAT, (-7,8,8), (12,-4.4,20.5,90,0,0)),
        (3, *RELEASE)],
    "flight": [
        (0, *RELEASE),
        (2, (16, -39, -10), (-78, -73, -3), (49, -19, -10), (78, -42, 6), (-23, 25, 9), (-6.7, -3.5, 16, 66, -38, 5)),
        (5, (12, -23, -6), (-51, -42, 3), (24, -17, -14), (41, -12, -6), (-15, 18, 8), (1, -7.2, 13.5, 44, -14, -11)),
        (10, *OPEN)],
    "catch": [
        (0, (9, -9, 2), (-83, -6, 2), (-36, -4, -5), (27, 13, -4), (-13, 13, 7), (4.9, -3.4, 20, 31, 16, -4)),
        (1.8, (0, 11, 3), (-63, 18, 10), (-58, 14, -7), (-13, 39, 16), (3, -5, 8), (7.9, -5.8, 12, -11, 32, 11)),
        (3.8, (6, 6, 0), (-46, 6, 6), (-21, 2, -4), (2, 42, 4), (-8, 9, 7), (6.9, -5.7, 14.5, 12, 34, -8)),
        (7, *READY)],
    "guard": [
        (0, *BLOCK),
        (14, (9, -17, 1), (-70, -23, -2), (-54, 21, -4), (-4, -4, -10), BLOCK[4], (4.1, -8.5, 16.2, -10, 25, -9)),
        (28, *BLOCK)],
    "brace": [
        (0, *BLOCK),
        (1, (4, -10, 4), (-61, -16, -2), (-47, 18, -4), (-16, 5, 2), (-14, 12, 9), (2.8, -5.5, 12.1, -21, 17, 3)),
        (3, (12, -21, 1), (-74, -19, -3), (-57, 21, 0), (1, -7, -12), BLOCK[4], (1.2, -7.9, 15.6, -7, 4, -10)),
        (5, *BLOCK)],

}

# Positive flexion magnitudes in degrees, right/left elbow then right/left knee.
# Endpoints of consecutive poses share the same flexion as well as the same grip.
REST = (35,20,14,11)
SET = (12,39,41,21)
THROW = (6,27,27,13)
FOLDS = {
    "ready": [REST,(37,21,14,11),REST],
    "windup": [REST,(24,29,23,14),(16,34,34,17),(13,38,40,21),SET],
    "aim": [SET,(13,40,42,21),SET],
    "cast": [SET,(10,40,38,22),(8,32,24,17),THROW],
    "flight": [THROW,(12,24,32,17),(32,30,24,14),(38,23,14,11)],
    "catch": [(10,27,22,14),(54,43,24,17),(44,34,17,13),REST],
    "guard": [(57,60,24,18),(55,62,24,18),(57,60,24,18)],
    "brace": [(57,60,24,18),(74,71,37,23),(49,56,28,20),(57,60,24,18)],
    "cut": [REST,(37,40,18,19),(18,32,22,17),(9,28,24,15),(26,24,29,17),
            (41,29,29,18),(43,27,20,16),REST],
    "reverse": [(41,29,29,18),(35,31,30,15),(12,32,18,24),(10,46,14,27),
                (32,42,16,24),(37,30,15,18),REST],
    "bash": [(43,46,18,23),(73,69,28,30),(46,43,25,21),(8,15,24,14),
             (14,22,26,14),(49,46,26,15),(40,31,19,14),REST],

}

LOOPS = {"ready", "aim", "guard"}
IMPACT = {"cut": (2, 5, 1.24), "reverse": (2, 5, 1.04), "bash": (3, 7, .78)}
BEATS = {
    "cut": [0,.65,1.3,2,3.3,5,7,9],
    "reverse": [0,1,2,3.4,5,7,9],
    "bash": [0,1.25,2,3,4,5.5,8,11]
}


def mul(a, b):
    x,y,z,w = a
    i,j,k,v = b
    return (w*i+x*v+y*k-z*j, w*j+y*v+z*i-x*k, w*k+z*v+x*j-y*i, w*v-x*i-y*j-z*k)


def quat(angles):
    x,y,z = [math.radians(t)/2 for t in angles]
    s,c = math.sin,math.cos
    return mul((0,0,s(z),c(z)), mul((0,s(y),0,c(y)), (s(x),0,0,c(x))))


def local(a,b):
    x,y,z,w = quat(a)
    return mul((-x,-y,-z,w),quat(b))


def rounded(values):
    return [round(v,7) or 0 for v in values]


def spline(rows):
    """Monotone Hermite between beats. No overshoot at a plant, change of direction or hold."""
    ticks = [r[0] for r in rows]
    keys = [sum(r[1:],()) for r in rows]
    def slope(i,j):
        if i==0 or i==len(rows)-1:
            return 0
        a = (keys[i][j]-keys[i-1][j]) / (ticks[i]-ticks[i-1])
        b = (keys[i+1][j]-keys[i][j]) / (ticks[i+1]-ticks[i])
        return 2*a*b/(a+b) if a*b>0 else 0
    for i,start in enumerate(ticks[:-1]):
        dt=ticks[i+1]-start
        count=min(6,math.ceil(dt*2))
        for n in range(count):
            u=n/count
            w=u*u*(3-2*u)
            yield start+u*dt, [a*(1-w)+b*w+dt*u*(1-u)*((1-u)*slope(i,j)-u*slope(i+1,j))
                               for j,(a,b) in enumerate(zip(keys[i],keys[i+1]))]
    yield ticks[-1], list(keys[-1])


def posture(name, angles):
    # Carry, aim and guard upright. Let shoulder yaw lead the swing.
    pitch, yaw, bank = angles
    if name == "bash":
        return pitch*.3, yaw, bank*.3
    if name in ("cut", "reverse", "flight", "cast"):
        return pitch*.2, yaw, bank*.25
    return 0, yaw, 0


def lower_view(loc):
    return (loc[0], loc[1] - 1.35, loc[2])


def poses(name,rows):
    body,view={},{}
    keys = [(*r[:7], r[7] if len(r)>7 else (0,0,0), flex)
            for r,flex in zip(rows,FOLDS[name],strict=True)]
    for tick,values in spline(keys):
        hip,right,left,face,legs,loc,angles,offset=[values[i:i+3] for i in range(0,24,3)]
        time=round(tick/20,7)
        def put(bone,rot=None,pos=None,tracks=body):
            key={"time":time}
            if rot is not None: key["rotation"]=rounded(rot)
            if pos is not None: key["translation"]=rounded(pos)
            tracks.setdefault(bone,[]).append(key)
        er,el,kr,kl=values[24:]
        hip=posture(name,hip)
        pelvis=(hip[0]*.32,hip[1]*.42,hip[2]*.32)
        put("pelvis",quat(pelvis))
        put("torso",local(pelvis,hip))
        put("head",local(hip,(hip[0]*.12,hip[1]*.08,hip[2]*.16)))
        bottoms=[]
        for side,sign,arm,elbow,leg,knee in (
                ("right",1,right,er,legs[0],kr),("left",-1,left,el,legs[1],kl)):
            upper=(arm[0]+.60*elbow,arm[1],arm[2])
            fore=(upper[0]-elbow,*upper[1:])
            put(side+"_upper_arm",local(hip,upper))
            put(side+"_lower_arm",local(upper,fore))
            # Terminal track is the disc's local rotation, never an extra wrist joint.
            if side=="right":
                put("right_hand",local(fore,face))
            thigh=(leg-knee/2,sign*6,sign*legs[2])
            shin=(leg+knee/2,*thigh[1:])
            put(side+"_upper_leg",local(pelvis,thigh))
            put(side+"_lower_leg",local(thigh,shin))

            # Support height is the lowest corner of the articulated shin, in model pixels.
            def y_axis(rot):
                x,y,z,w=quat(rot)
                return (2*(x*y+w*z),1-2*(x*x+z*z),2*(y*z-w*x))
            x,y,z=y_axis(shin)
            bottoms.append(-sign*1.9*y_axis(pelvis)[0]+6*(y_axis(thigh)[1]+y)+2*(abs(x)+abs(z)))
        offset[1]+=12-max(bottoms)
        put("root",pos=offset)
        # View translations use screen right. The authored yaw and roll are in
        # model space (+X wearer-left). Reverse those axes for a right-hand camera.
        pitch,yaw,roll=angles
        put("right_hand",quat((pitch,-yaw,-roll)),lower_view(loc),view)
    return body,view


def publish(name,rows):
    if name in BEATS:
        rows=[(t,*r[1:]) for t,r in zip(BEATS[name],rows,strict=True)]
    duration=rows[-1][0]
    ident="xgeneration:captain/"+name
    def write(path,data):
        path.parent.mkdir(parents=True,exist_ok=True)
        if not path.exists() or path.read_bytes()!=data:
            path.write_bytes(data)
    for camera,tracks in enumerate(poses(name,rows)):
        path=("captain/view/" if camera else "captain/")+name+".json"
        clip=dict(format=1,id="xgeneration:"+path[:-5],length=duration/20,loop=name in LOOPS,tracks=tracks)
        data=(json.dumps(clip,separators=(",",":")).replace('},{"time"', '},\n{"time"')+"\n").encode()
        write(ASSETS/path,data)
        if not camera:
            write(DATA/"engine_motion"/path,data)
    events,boxes=[],[]
    def marker(tick,key):
        events.append(dict(tick=tick,kind="marker",id="xgeneration:captain/"+key))
    def sound(tick,key,pitch):
        events.append(dict(tick=tick,kind="sound",id="minecraft:"+key,volume=.75,pitch=pitch,socket="right_hand"))
    if name in IMPACT:
        contact,chain,pitch=IMPACT[name]
        sound(contact-1,"entity.player.attack.sweep",pitch)
        marker(contact,"contact")
        marker(chain,"chain")
        boxes.append(dict(id="rim",bone="right_hand",role="hit",startTick=contact,endTick=contact+1,
                          shape="box",center=[0,2,0],halfExtents=[7.8,7.8,7.8],rotation=[0,0,0,1]))
    elif name=="cast":
        marker(duration,"release")
        sound(duration,"item.trident.throw",1.2)
    elif name=="catch":
        sound(0,"item.armor.equip_iron",1.25)
    elif name=="windup":
        marker(duration,"aim")
    elif name=="guard":
        sound(0,"item.armor.equip_chain",1.25)
    track=dict(id="body",clip=ident,startTick=0,endTick=duration,clipStart=0,clipEnd=duration/20,
               blendInTicks=0,blendOutTicks=0,mask="all",weight=1)
    action=dict(format=1,id=ident,durationTicks=duration,poseMode="r15",tags=["xgeneration:captain"],
                tracks=[track],events=events,colliders=boxes)
    raw=(json.dumps(action,indent=2)+"\n").encode()
    for root in (DATA,ASSETS.parent):
        write(root/"engine_action/captain"/(name+".json"),raw)


if __name__=="__main__":
    for name,rows in ACTIONS.items():
        publish(name,rows)
