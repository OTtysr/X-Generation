"""Build the original mono positional audio for Magneto. Requires NumPy and oggenc/oggenc2.
Usage: python tools/magneto_orb_audio.py <path-to-oggenc>
"""
from pathlib import Path
import io, subprocess, sys, wave
import numpy as np

OUT = Path(__file__).resolve().parents[1] / "src/main/resources/assets/xgeneration/sounds/magneto"
SR = 44100
def make(kind, seed):
    rng = np.random.default_rng(seed)
    n = int(SR * {"launch": .34,"thud": .23,"knock": .24,"crack": .23,"ring": .47}[kind])
    t = np.arange(n)/SR
    noise = rng.standard_normal(n)
    def tail(tau,start=0.,attack=.0012):
        q = np.maximum(0,t-start)
        return (1-np.exp(-q/attack))*np.exp(-q/tau)
    def tone(freq): return np.sin(2*np.pi*freq*t)
    def band(hz,width):
        bins=np.fft.rfftfreq(n,1/SR)
        b=np.fft.irfft(np.fft.rfft(noise)*np.exp(-.5*((bins-hz)/width)**2),n)
        return b/(3*np.sqrt(np.mean(b*b))+.00001)
    if kind=="launch":
        # Compressed air breaks first, then a short gliding pair of magnetised overtones.
        press=2*np.pi*(180*t + 14*(1-np.exp(-t/.060)))
        y=.48*tail(.053)*np.sin(press)+.25*tail(.064,.012)*band(1450,540)
        y+=.22*tail(.082,.018)*np.sin(2.23*press)+.21*tail(.035,.009)*band(3600,1000)
    elif kind=="thud":
        ph=2*np.pi*(79*t+1.7*(1-np.exp(-t/.012)))
        y=.76*tail(.046)*np.sin(ph)+.30*tail(.022)*band(350,170)+.21*tail(.025,.004)*band(700,260)
    elif kind=="knock":
        y=.56*tail(.036)*tone(176)+.40*tail(.029,.001)*tone(398)+.19*tail(.017)*tone(895)
        y+=.36*tail(.023)*band(1350,720)+.045*tail(.025,.034)*band(750,400)
    elif kind=="crack":
        ph=2*np.pi*(123*t+1.25*(1-np.exp(-t/.008)))
        y=.64*tail(.038)*np.sin(ph)+.48*tail(.015)*band(2300,900)+.24*tail(.026)*band(600,300)
        y+=.19*tail(.013,.014)*band(1300,580)+.09*tail(.011,.032)*band(880,300)
    else:
        y=.50*tail(.044)*tone(167)+.43*tail(.085)*tone(709)+.34*tail(.074,.0006)*tone(1151)
        y+=.20*tail(.047)*tone(1841)+.12*tail(.022)*tone(2938)+.33*tail(.010)*band(3000,1300)
    y*=np.minimum(1,(n-1-np.arange(n))/(SR*.018))
    y=.88*y/(np.max(np.abs(y))+1e-8)
    wavebytes=io.BytesIO()
    with wave.open(wavebytes,'wb') as w:
        w.setparams((1,2,SR,0,'NONE','not compressed'))
        w.writeframes((y*32767).astype('<i2').tobytes())
    return wavebytes.getvalue()

if __name__=="__main__":
    OUT.mkdir(parents=True,exist_ok=True)
    for i,k in enumerate(("launch","thud","knock","crack","ring")):
        subprocess.run([sys.argv[1],"-Q","-q","5","-o",str(OUT/f"orb_{k}.ogg"),"-"],
                       input=make(k,20261222+i),check=True)
