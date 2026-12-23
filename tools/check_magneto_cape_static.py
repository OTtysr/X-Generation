"""Regression check: dynamic Magneto capes must not change the approved suit art."""
from hashlib import sha256
from pathlib import Path
from argparse import ArgumentParser
import zipfile

ROOT=Path(__file__).resolve().parents[1]
RES=ROOT/"src/main/resources"
ASSETS="assets/xgeneration/"
APPROVED={
 "textures/entity/magneto/suits/authored/97.png":"42d66e4dfa9cdf0ad2c2684cfe6f3db9052efa549b270713bb65048dabd29230",
 "textures/entity/magneto/suits/authored/apocalypse.png":"4ecbe6a21912952c690250df14396c87a53bad11773f08d07286cc9486a7aaaa",
 "textures/entity/magneto/suits/authored/doomsday.png":"f3621d80a104c82571295e01ec31b40fad48b07803da45e44bbc3ddb2f92cb83",
 "textures/entity/magneto/suits/authored/movie.png":"a33fb4f53b039f14a2f0b7876a0f9637e442a7234f192d70e0afe50b40e49f7c",
 "geo/armor/magneto/97.geo.json":"ed315c1de387e7736e666f08bdb2f0bc92d05c33a9333a2a67c51f11f5ac19e9",
 "geo/armor/magneto/apocalypse.geo.json":"83c973433911ca8a5b0abefb9da971101cac1978c27854bbb789a25d9a09ce79",
 "geo/armor/magneto/doomsday.geo.json":"d5fe65289fbd bca ceede5615e0d9d100ade633ba347f180d47b8f11e69875fc6".replace(" ",""),
 "geo/armor/magneto/movie.geo.json":"ba93a12d80e74e8ef82e64fec512fd04b3ad2623deB1394457d41c5de66fb212".lower(),
}
def main():
    p=ArgumentParser(description=__doc__);p.add_argument("--jar",type=Path);a=p.parse_args()
    errors=[]; checks=0
    for name,h in APPROVED.items():
        f=RES/(ASSETS+name); checks+=1
        if not f.is_file() or sha256(f.read_bytes()).hexdigest()!=h: errors.append(name)
    if a.jar:
        with zipfile.ZipFile(a.jar) as z:
            for name,h in APPROVED.items():
                f=ASSETS+name;checks+=1
                if f not in z.namelist() or sha256(z.read(f)).hexdigest()!=h: errors.append("JAR: "+name)
            for cls in ["MagnetoCapeMesh","MagnetoCapeMotion","MagnetoCapeFlightState","MagnetoSuitClient"]:
                checks+=1
                if "dev/xgeneration/magneto/client/"+cls+".class" not in z.namelist(): errors.append("Missing runtime cape class "+cls)
    for name in errors: print("FAIL: approved v2 artwork or runtime changed",name)
    print(f"{checks-len(errors)}/{checks} approved artwork and cape package regressions")
    return int(bool(errors))
if __name__=="__main__": raise SystemExit(main())
