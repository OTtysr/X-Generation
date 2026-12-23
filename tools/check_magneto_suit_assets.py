"""Read-only checks for Magneto's 16 wardrobe items and authored game assets.
Run with the project's Pillow-enabled Python. Optionally pass a built --jar.
"""
from argparse import ArgumentParser
from collections import defaultdict
from hashlib import sha256
from io import BytesIO
from math import isfinite
from pathlib import Path
import json, zipfile
from PIL import Image

ROOT = Path(__file__).resolve().parents[1]
RES = ROOT / "src/main/resources"
A, D = "assets/xgeneration", "data/xgeneration"
STYLES = ("97", "movie", "apocalypse", "doomsday")
PARTS = ("helmet", "chestplate", "leggings", "boots")
errors = []; checks = 0
def check(ok, name):
    global checks
    checks += 1
    if not ok: errors.append(name)
def j(path):
    return json.loads((RES / path).read_text(encoding="utf-8-sig"))
def signature(r):
    key = r.get("key", {})
    # A shaped recipe may match reflected as well as drawn.
    grid = tuple(tuple(json.dumps(key.get(t), sort_keys=True) for t in row) for row in r["pattern"])
    return min(grid, tuple(row[::-1] for row in grid))
def rgbapng(path):
    with Image.open(BytesIO((RES/path).read_bytes())) as im:
        im.load()
        check(im.format == "PNG" and im.mode == "RGBA", path+" format")
        return im.copy().convert("RGBA")
def norm(x): return "".join(c for c in x.lower() if c.isalnum())
from math import radians,sin,cos,floor
def visible_head(g,im): 
    head=next(b for b in g["bones"] if b["name"].lower()=="head")
    def cover(x,y):
        for c in head["cubes"]:
            x0,y0,z0=c["origin"];w,h,d=c["size"]
            if z0 > -3.98: continue  # geometry behind the player's front skin
            angle=radians(c.get("rotation",[0,0,0])[2]); px,py,_=c.get("pivot",[0,0,0])
            dx,dy=x-px,y-py
            X=px+cos(angle)*dx+sin(angle)*dy;Y=py-sin(angle)*dx+cos(angle)*dy
            if not (x0<=X<x0+w and y0<=Y<y0+h):continue
            f=c["uv"].get("north")
            if f:
                u,v=f["uv"]; uw,vh=f["uv_size"]
                if im.getpixel((min(63,max(0,floor(u+uw*(1-(X-x0)/w)))),min(63,max(0,floor(v+vh*(1-(Y-y0)/h))))))[3]>0:return True
        return False
    # Track eye and mouth sample cells only, not general light or opacity.
    return [not cover(x,27.55) for x in (-1.9,1.9)]+[not cover(0,25.55)]
def main():
    p=ArgumentParser(description=__doc__); p.add_argument("--jar", type=Path)
    p.add_argument("--items-only", action="store_true"); args=p.parse_args()
    recipes=defaultdict(list); assets=set(); hashes=defaultdict(set)
    for f in (RES/D/"recipes").glob("*.json"):
        r=json.loads(f.read_text(encoding="utf-8-sig"))
        if "pattern" in r and "key" in r: recipes[signature(r)].append(f.stem)
    langs={}
    for loc in ("en_us","zh_cn"):
        path=f"{A}/lang/{loc}.json"; langs[loc]=j(path); assets.add(path)
    for style in STYLES:
        for part in PARTS:
            n=f"magneto_suit_{style}_{part}"; identifier="xgeneration:"+n
            icon=f"{A}/textures/item/{n}.png"; model=f"{A}/models/item/{n}.json"
            recipe=f"{D}/recipes/{n}.json"; adv=f"{D}/advancements/recipes/equipment/{n}.json"
            assets.update((icon,model,recipe,adv)); r=j(recipe); met=j(model); v=j(adv); im=rgbapng(icon)
            for loc,contents in langs.items():
                check(bool(contents.get(f"item.xgeneration.{n}")),n+" "+loc)
            check(met["textures"].get("layer0")=="xgeneration:item/"+n, n+" icon reference")
            check(im.size==(16,16) and im.getchannel("A").getextrema()==(0,255), n+" item size/alpha")
            hashes[part].add(sha256(im.tobytes()).hexdigest())
            check(r["result"].get("item")==identifier and r.get("type")=="minecraft:crafting_shaped", n+" recipe")
            check(recipes[signature(r)]==[n], n+" recipe matches "+str(recipes[signature(r)]))
            check(identifier in v["rewards"]["recipes"],n+" recipe unlock")
        if args.items_only: continue
        geo=f"{A}/geo/armor/magneto/{style}.geo.json"; tex=f"{A}/textures/entity/magneto/suits/authored/{style}.png"
        assets.update((geo,tex))
        if not (RES/geo).is_file() or not (RES/tex).is_file():
            check(False,style+" authored geometry or atlas not present"); continue
        atlas=rgbapng(tex); g=j(geo)["minecraft:geometry"][0]; desc=g["description"]
        check(atlas.size==(64,64) and desc["texture_width"]==desc["texture_height"]==64,style+" native 64x64")
        check(atlas.getchannel("A").getextrema()==(0,255),style+" texture alpha")
        raw={b["name"]:b for b in g["bones"]}; bones={norm(k):b for k,b in raw.items()}
        required={"head","body","leftarm","rightarm","leftleg","rightleg","cape","rightboot","leftboot"}
        check(required<=bones.keys(),style+" missing bones "+repr(required-bones.keys()))
        for child,parent in (("cape","body"),("leftboot","leftleg"),("rightboot","rightleg")):
            if child in bones: check(norm(bones[child].get("parent",""))==parent,style+" "+child+" parent")
        for label,clear in zip(("left eye","right eye","mouth"),visible_head(g,atlas)): check(clear,style+" face aperture "+label)
        nc=0
        for name,b in raw.items():
            check(not b.get("parent") or b["parent"] in raw,style+" missing parent "+name)
            for c in b.get("cubes",[]):
                nc+=1
                check(c.get("inflate",0)==0,style+" inflate "+name)
                uv=c.get("uv",{}); check(isinstance(uv,dict),style+" expected per-face UV "+name)
                if isinstance(uv,dict):
                    for side,f in uv.items():
                        u,v=f["uv"]; w,h=f["uv_size"]
                        check(all(isfinite(n) and -0.0001<=n<=64.0001 for n in (u,v,u+w,v+h)),style+" out-of-bounds "+name+"/"+side)
        check(nc>6,style+" incomplete geometry")
        print(f"{style}: {len(raw)} bones / {nc} cubes; 64x64")
    for part,v in hashes.items(): check(len(v)==4,part+" icons must differ by style")
    if args.jar:
        with zipfile.ZipFile(args.jar) as z:
            for k in sorted(assets): check(k in z.namelist() and z.read(k)==(RES/k).read_bytes(),"JAR stale/missing "+k)
            check("dev/xgeneration/magneto/MagnetoSuits.class" in z.namelist(),"JAR registry")
            check("dev/xgeneration/magneto/client/MagnetoSuitClient.class" in z.namelist(),"JAR client armor")
    for e in errors: print("FAIL:",e)
    print(f"{checks-len(errors)}/{checks} static checks (not an in-game test)")
    return bool(errors)
if __name__=="__main__": raise SystemExit(main())

