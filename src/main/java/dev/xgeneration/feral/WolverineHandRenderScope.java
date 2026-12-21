package dev.xgeneration.feral;

/** PlayerRenderer reuses its full player model while drawing an isolated first-person hand. */
public final class WolverineHandRenderScope {
    private static final ThreadLocal<Integer> DEPTH=ThreadLocal.withInitial(()->0);
    private WolverineHandRenderScope(){}
    public static void begin(){DEPTH.set(DEPTH.get()+1);}
    public static void end(){
        int depth=DEPTH.get();
        if(depth<=1)DEPTH.remove();
        else DEPTH.set(depth-1);
    }
    public static void reset(){DEPTH.remove();}
    public static boolean active(){return DEPTH.get()>0;}
}
