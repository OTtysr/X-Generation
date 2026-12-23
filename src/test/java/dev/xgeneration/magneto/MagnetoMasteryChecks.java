package dev.xgeneration.magneto;

/** Pure progress and cooldown boundaries used by both server skills. */
public final class MagnetoMasteryChecks {
    public static void main(String... args){
        int checks=0;
        for(int r=-1;r<=5;r++)for(int h=-1;h<=9;h++){
            var p=new MagnetoProgression.Progress(r,h);
            boolean cap=r>=4&&h>=8;
            if(p.complete()!=cap||p.returns()!=Math.max(0,Math.min(4,r))||p.impacts()!=Math.max(0,Math.min(8,h)))throw new AssertionError(p);
            for(int base:new int[]{-1,0,1,2,5,12,80,100,200,Integer.MAX_VALUE}){
                int expected=base<=0?0:cap?(int)Math.ceil(base*.6):base;
                if(p.cooldown(base)!=expected)throw new AssertionError(p+" "+base);
                checks++;
            }
        }
        System.out.println("OK "+checks+" mastery boundary / cooldown combinations");
    }
}
