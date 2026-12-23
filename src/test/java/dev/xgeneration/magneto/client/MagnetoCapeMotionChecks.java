package dev.xgeneration.magneto.client;

import dev.xgeneration.magneto.client.MagnetoCapeFlightState.Kind;
import dev.xgeneration.magneto.client.MagnetoCapeFlightState.Sample;
import dev.xgeneration.magneto.client.MagnetoCapeMotion.State;

/** Deterministic checks for the cape field; no registered game or client required. */
public final class MagnetoCapeMotionChecks {
    private static void require(boolean good, String message) {
        if (!good) throw new AssertionError(message);
    }

    private static Sample input(Kind kind,float speed,float forward,float lateral,float vertical,float turn,
                                float crouch,float active) {
        return new Sample(kind,speed,forward,lateral,vertical,turn,crouch,1f,active);
    }

    private static float[] vertex(State state,float u,float v) {
        float[] out = new float[3];
        MagnetoCapeMotion.deform(state,16f*u-8f,21f*v,2f*v,u,v,out);
        return out;
    }

    private static float distance(float[] a,float[] b) {
        return (float)Math.sqrt((a[0]-b[0])*(a[0]-b[0])+(a[1]-b[1])*(a[1]-b[1])+(a[2]-b[2])*(a[2]-b[2]));
    }

    public static void main(String[] args) {
        Sample ground=input(Kind.GROUND,0,0,0,0,0,0,0);
        Sample hover=input(Kind.HOVER,0,0,0,0,0,0,1);
        Sample boost=input(Kind.BOOST,1.8f,1.8f,0,0,0,0,1);
        Sample side=input(Kind.HOVER,1,0,1,0,0,0,1);
        Sample turn=input(Kind.HOVER,0,0,0,0,40,0,1);
        State standing=MagnetoCapeMotion.settle(ground);
        State flying=MagnetoCapeMotion.settle(hover);
        State sprint=MagnetoCapeMotion.settle(boost);
        require(flying.open()>=.40f&&flying.open()<=.65f,"hover fan width");
        float[] edgeA=vertex(flying,0,1),edgeB=vertex(flying,1,1);
        require((edgeB[0]-edgeA[0])/16f > 1.40f&&(edgeB[0]-edgeA[0])/16f<1.65f,"hover visual fan");
        float[] hem=vertex(flying,.5f,1);
        require(21f-hem[1]>=4f&&21f-hem[1]<=6f,"hover hem rise");
        require(hem[2]-2f>=4f&&hem[2]-2f<=7f,"hover hem rear projection");
        require(sprint.trail()>=.6f&&sprint.trail()<=1.5f&&sprint.open()<.1f
            &&sprint.lift()<=-1.5f&&sprint.lift()>=-3.5f,"boost trailing compact shape");
        // If the visual pose becomes prone while simulation still retains a complete
        // hover state, the actual silhouette must not briefly erect a sail over the back.
        require(MagnetoCapeMotion.alignToFlight(flying,0f).equals(flying),"upright unaffected");
        State prone = MagnetoCapeMotion.alignToFlight(flying,1f);
        require(prone.trail()<=1.151f&&prone.lift()<=-1.34f&&prone.ripple()<=.651f,"prone guard");
        int orientations=0;
        for(State retained:new State[]{standing,flying,sprint,MagnetoCapeMotion.settle(side),MagnetoCapeMotion.settle(turn)}) {
            for(int a=0;a<=90;a++) {
                float opacity=a/90f;
                State aligned=MagnetoCapeMotion.alignToFlight(retained,opacity);
                for(int j=0;j<=10;j++) {
                    float u=j/10f;
                    require(distance(vertex(aligned,u,0),vertex(retained,u,0))==0,"prone shoulder shifted");
                    if (a>0) {
                        State last=MagnetoCapeMotion.alignToFlight(retained,(a-1)/90f);
                        require(distance(vertex(aligned,u,1),vertex(last,u,1))<.25f,"pose alignment jumps");
                    }
                    if(a==90) {
                        float[] p = vertex(aligned,u,1);
                        require(p[2]-2f<2.4f&&p[1]>=21.7f,"aligned hem vertical sail");
                    }
                    orientations++;
                }
            }
        }
        require(MagnetoCapeMotion.settle(input(Kind.HOVER,.5f,.5f,0,0,0,0,1)).trail() > MagnetoCapeMotion.settle(input(Kind.HOVER,.5f,-.5f,0,0,0,0,1)).trail()+1f,"same-speed forward/back difference");
        require(MagnetoCapeMotion.settle(side).drift() < -2.9f,"sideways drift opposing acceleration");
        require(MagnetoCapeMotion.settle(turn).drift() < -1.8f,"yaw drag opposing turn");
        require(MagnetoCapeMotion.settle(turn).turn() < -.9f,"yaw cross twist");
        int points=0; float peakStep=0;
        State s=standing;
        for(Sample in:new Sample[]{hover,side,turn,boost,ground,hover,ground}) {
            for (int tick=0;tick<32;tick++) {
                State goal=MagnetoCapeMotion.advance(s,in);
                require(distance(vertex(MagnetoCapeMotion.interpolate(s,goal,0f),.31f,.99f),vertex(s,.31f,.99f)) < 1e-5f,"partial zero");
                State mid=MagnetoCapeMotion.interpolate(s,goal,.5f);
                State twice=MagnetoCapeMotion.interpolate(s,goal,.5f);
                require(mid.equals(twice),"re-render advances time");
                peakStep=Math.max(peakStep,distance(vertex(s,.1f,1),vertex(goal,.1f,1))); require(peakStep < 5f,"abrupt hem motion "+peakStep);
                for(int i=0;i<=10;i++) {
                    float u=i/10f;
                    float[] root=vertex(mid,u,0);
                    require(root[0]==16f*u-8f&&root[1]==0f&&root[2]==0f,"root moved");
                    float prevY=0;
                    for(int j=0;j<=20;j++) {
                        float v=j/20f;
                        float[] p=vertex(mid,u,v);
                        require(Float.isFinite(p[0])&&Float.isFinite(p[1])&&Float.isFinite(p[2]),"nonfinite cloth point");
                        require(p[2]>=2f*v,"mesh entered body through rest plane");
                        require(p[1]+.0001f>=prevY,"hem doubled/flipped into shoulder");
                        if(i>0)require(p[0]>vertex(mid,(i-1)/10f,v)[0],"crosswise fold inversion");
                        prevY=p[1];points++;
                    }
                }
                s=goal;
            }
        }
        require(Math.abs(s.open()-standing.open())<.005f,"landing width did not settle");
        require(Math.abs(s.trail()-standing.trail())<.03f,"landing swing did not settle");
        require(Math.abs(s.lift()-standing.lift())<.03f,"landing height did not settle");
        System.out.println("OK: "+points+" mesh points, "+orientations+" pose-alignment samples, max tick step "+peakStep+" px, exact shoulder anchors, independent tick interpolation, fan/drift/boost/landing bounds");
    }
}
