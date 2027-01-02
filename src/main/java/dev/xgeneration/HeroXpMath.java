package dev.xgeneration;

/** XP units are cumulative, 100 per level; native challenges remain authoritative. */
final class HeroXpMath {
    private HeroXpMath() {}
    static int clamp(long xp,int cap) {return (int)Math.max(0,Math.min((long)cap,xp));}
    static int visible(int nativeXp,int retainedXp,int cap){return clamp(Math.max(nativeXp,retainedXp),cap);}
    static int add(int current,int amount,int cap){return clamp((long)current+amount,cap);}
    static int level(int nativeXp,int cap){return 1+clamp(nativeXp,cap)/100;}
}