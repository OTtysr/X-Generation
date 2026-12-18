package dev.xgeneration.storm;

import java.util.Arrays;
import java.util.SplittableRandom;
import net.minecraft.client.Minecraft;
import net.minecraft.client.player.AbstractClientPlayer;
import net.minecraft.util.Mth;
import net.minecraft.world.level.ClipContext;
import net.minecraft.world.phys.HitResult;
import net.minecraft.world.phys.Vec3;

/** Harmless lightning that forks above the player and feeds both raised palms. */
final class StormRechargeFx {
    private static final Vec3 FORWARD = new Vec3(0, 0, 1);
    private static final int BLUE=0x569cff, AZURE=0x8ceaff, WHITE=0xf3ffff, INDIGO=0x958aff;
    private static final int LIFE=14, NODES=10, FORKS=5, ARC_SEGMENTS=10;
    record PalmContacts(int entity,Vec3 left,Vec3 right,float partialTick,long gameTick) {}
    record CloudStrike(int entity,Vec3 origin,Vec3 cloudOrigin,long gameTick) {}
    record LightningDensity(int entity,int columns,int arcs,long gameTick) {}
    private record Arc(int anchor,boolean left,double delay,double phase,double bank,double depth,
                       double[] kink,double[] twist,boolean indigo) {}
    private static PalmContacts lastPalmContacts;
    private static CloudStrike lastCloudStrike;
    private static LightningDensity lastDensity;

    private StormRechargeFx() {}

    static PalmContacts lastPalmContacts() { return lastPalmContacts; }
    static CloudStrike lastCloudStrike() { return lastCloudStrike; }
    static LightningDensity lastDensity() { return lastDensity; }

    static void accept(StormInfusionFx.Cue cue) {
        if(cue.kind()!=StormInfusionFx.Kind.RECHARGE_HIT)return;
        var mc=Minecraft.getInstance();
        if(mc.level==null || mc.player==null)return;
        if(!(mc.level.getEntity(cue.entity()) instanceof AbstractClientPlayer caster)
                || !StormControls.recharging(caster))return;
        Vec3 chest=cue.a();
        Vec3 facing=horizontal(cue.b());
        Vec3 lateral=new Vec3(facing.z,0,-facing.x);
        float power=Mth.clamp(cue.strength(),0,1);
        var source=StormRechargeCloud.find(caster);
        if(source==null)return;
        Vec3[] cloudStarts=source.origins(1);
        if(cloudStarts==null || cloudStarts.length==0)return;
        Vec3 cloudOrigin=cloudStarts[0];
        if(!StormInfusionFx.finite(cloudOrigin) || cloudOrigin.y<=chest.y+.26)return;
        Vec3 front=chest.add(facing.scale(.54));
        // Reject blocked airspace instead of drawing a disconnected bolt beneath a roof.
        if(!clearPath(mc,caster,chest.add(0,.20,0),cloudOrigin)
                || !clearPath(mc,caster,front.add(0,.20,0),cloudOrigin))return;
        double leaderY=cloudOrigin.y;
        double skyHeight=leaderY-chest.y;

        long seed=mc.level.getGameTime()*812531L+cue.entity()*34513L
                +Double.doubleToLongBits(chest.x*.19+chest.z*.37);
        var rng=new SplittableRandom(seed);
        // The trunk stops well above and in front of the head. All paths below this
        // fork travel outward to a palm; none continue down the body's centreline.
        Vec3 leftStart=palmEndpoint(cue,true,1),rightStart=palmEndpoint(cue,false,1);
        double palmY=Math.max(leftStart.y,rightStart.y);
        double airGap=leaderY-palmY;
        double splitHeight=airGap>=.84
                ? Mth.clamp(palmY+airGap*.46,palmY+.42,leaderY-.42)-chest.y
                : skyHeight*.67;
        Vec3 approach=cloudOrigin.subtract(front).multiply(1,0,1);
        Vec3 junction=front.add(0,splitHeight,0).add(approach.scale(Math.min(.22,3.0/Math.max(1,approach.length()))));
        var spine=new Vec3[NODES];
        spine[0]=junction;
        double drift=Math.min(1,(skyHeight-splitHeight)*.33);
        double lean=signed(rng)*1.1*drift;
        spine[NODES-1]=cloudOrigin;
        for(int i=1;i<NODES-1;i++){
            double rise=i/(NODES-1.0);
            double edge=Math.sin(Math.PI*rise);
            double shell=(.27+rise*.72)*drift*edge;
            spine[i]=junction.lerp(cloudOrigin,rise).add(lateral.scale(lean*edge+signed(rng)*shell))
                    .add(facing.scale(-.72*rise*drift*edge+signed(rng)*shell*.67));
        }
        var forks=new Vec3[FORKS][];
        for(int i=0;i<FORKS;i++){
            Vec3 start=spine[3+i];
            double reach=(.82+rng.nextDouble()*1.35)*drift*(i%2==0?1:-1);
            double depth=signed(rng)*1.14*drift;
            double drop=(skyHeight-splitHeight)*.19;
            forks[i]=new Vec3[]{
                    start,
                    start.add(lateral.scale(reach*.49)).add(facing.scale(depth*.66)).add(0,-drop*.31,0),
                    start.add(lateral.scale(reach*.74)).add(facing.scale(depth*.38)).add(0,-drop*.57,0),
                    start.add(lateral.scale(reach)).add(facing.scale(depth)).add(0,-drop,0)
            };
        }
        Arc[] arcs=makeArcs(mc,caster,cloudStarts,leftStart,rightStart,lateral,rng);

        StormInfusionVisuals.add(LIFE,(p,t)->{
            double age=t*LIFE;
            if(age<=0 || age>=LIFE || mc.level==null || !StormControls.recharging(caster)
                    || StormRechargeCloud.find(caster)!=source || !source.renderedThisFrame())return;
            boolean ownFirstPerson=mc.player!=null && mc.player.getId()==cue.entity()
                    && mc.options.getCameraType().isFirstPerson();
            float partial=(float)(age-Math.floor(age));
            Vec3[] anchors=source.origins(partial);
            // Neither a disabled nor a replaced native pass may leave a bolt in empty sky.
            if(anchors==null || anchors.length==0 || !nativeRoot(source,anchors[0],partial))return;
            Vec3 cloudFrame=anchors[0];
            Vec3 cloudMotion=cloudFrame.subtract(cloudOrigin);
            Vec3 left=palmEndpoint(cue,true,partial),right=palmEndpoint(cue,false,partial);
            Vec3 separation=right.subtract(left);
            Vec3 handAxis=new Vec3(separation.x,0,separation.z).normalize();
            if(handAxis.lengthSqr()<.1)handAxis=lateral;
            double heroAge=age>=7.22 ? age-7.22 : age;
            float heroPower=age>=7.22 ? power*.64f : power;
            long gameTick=mc.level.getGameTime();
            int columns=0,branches=0;
            if(heroAge>0 && stroke(heroAge,1)>=.025f){
                branches=drawColumn(p,spine,forks,cloudMotion,heroPower,heroAge,ownFirstPerson);
                columns=1;
                lastCloudStrike=new CloudStrike(cue.entity(),spine[NODES-1].add(cloudMotion),cloudFrame,gameTick);
            }
            boolean leftHit=drawDelivery(p,junction,left,handAxis.scale(-1),facing,heroPower,heroAge,ownFirstPerson);
            boolean rightHit=drawDelivery(p,junction,right,handAxis,facing,heroPower,heroAge,ownFirstPerson);
            if(leftHit)branches++;
            if(rightHit)branches++;
            if(leftHit && rightHit && mc.level!=null)
                lastPalmContacts=new PalmContacts(cue.entity(),left,right,partial,gameTick);
            float strength=(float)(.62+.38*power);
            if(heroAge>.82) {
                harvest(p,left,handAxis.scale(-1),heroAge,strength,ownFirstPerson);
                harvest(p,right,handAxis,heroAge,strength,ownFirstPerson);
            }
            for(Arc arc:arcs){
                if(arc==null || arc.anchor>=anchors.length)continue;
                Vec3 origin=anchors[arc.anchor];
                if(!nativeRoot(source,origin,partial))continue;
                double local=age-arc.delay;
                if(local<=0)continue;
                double surge=pulse((local+arc.phase)%4.6,1.9,1.55);
                if(surge>.12)p.cloudLight(origin,2.75,0x85c3ff,surge*.72);
                int sideBranches=drawArc(p,arc,origin,arc.left ? left : right,
                        arc.left ? handAxis.scale(-1) : handAxis,facing,local,power,ownFirstPerson);
                if(sideBranches>=0){columns++;branches+=sideBranches;}
            }
            lastDensity=new LightningDensity(cue.entity(),columns,branches,gameTick);
        });
    }

    private static boolean nativeRoot(StormRechargeCloud.Source source,Vec3 point,float partial) {
        return StormInfusionFx.finite(point) && source.onCloud(point,partial);
    }

    private static Arc[] makeArcs(Minecraft mc,AbstractClientPlayer caster,Vec3[] starts,
                                   Vec3 left,Vec3 right,Vec3 lateral,SplittableRandom random) {
        var ordered=new Integer[starts.length-1];
        int size=0;
        for(int i=1;i<starts.length;i++)
            if(StormInfusionFx.finite(starts[i]))ordered[size++]=i;
        Vec3 palmOrder = right.subtract(left).multiply(1,0,1).normalize();
        Vec3 orderAxis = palmOrder.lengthSqr()>.1 ? palmOrder : lateral;
        Arrays.sort(ordered,0,size,(a,b)->Double.compare(starts[a].dot(orderAxis),starts[b].dot(orderAxis)));
        var arcs=new Arc[size];
        for(int i=0;i<size;i++){
            int anchor=ordered[i];
            boolean onLeft=i<size/2;
            Vec3 palm=onLeft ? left : right;
            if(!clearPath(mc,caster,palm.add(0,.13,0),starts[anchor]))continue;
            double[] kink=new double[ARC_SEGMENTS],twist=new double[ARC_SEGMENTS];
            for(int j=1;j<ARC_SEGMENTS;j++){
                kink[j]=signed(random)*(.61+random.nextDouble()*.37);
                twist[j]=signed(random)*(.36+random.nextDouble()*.30);
            }
            // Interleave all three banks from the first frames. Offset their return
            // strokes so that a quieter strand is always flanked by a bright one.
            double lane=1.0-2.0*Math.abs((i+.5)/size-.5);
            arcs[i]=new Arc(anchor,onLeft,.035*((anchor-1)%8)+random.nextDouble()*.45,
                    (anchor*1.753)%4.6,.3+lane*1.24+signed(random)*.78,
                    signed(random)*1.52,kink,twist,anchor%3==1);
        }
        return arcs;
    }

    private static boolean clearPath(Minecraft mc,AbstractClientPlayer caster,Vec3 origin,Vec3 end){
        var hit=mc.level.clip(new ClipContext(origin,end,ClipContext.Block.COLLIDER,ClipContext.Fluid.NONE,caster));
        return hit.getType()==HitResult.Type.MISS;
    }

    /** Resolve true posed world coordinates; off-camera or untracked entities still get two distinct contacts. */
    static Vec3 palmEndpoint(StormInfusionFx.Cue cue,boolean left,float partial) {
        var level=Minecraft.getInstance().level;
        if(level!=null && level.getEntity(cue.entity()) instanceof AbstractClientPlayer player){
            Vec3 pose=StormRechargePose.palm(player,left,partial);
            if(StormInfusionFx.finite(pose) && pose.distanceToSqr(cue.a())<16)return pose;
        }
        Vec3 forward=horizontal(cue.b());
        Vec3 right=new Vec3(forward.z,0,-forward.x);
        return cue.a().add(right.scale(left?-.54:.54)).add(forward.scale(.20)).add(0,.78,0);
    }

    private static float stroke(double age,double height) {
        // The return strike crawls upward from the palms after the leader connects.
        double returns=pulse(age,1.38+height*.80,1.02)*.83
                +pulse(age,4.18+height*.64,.73)*.48;
        return (float)Math.min(1,.74*fall(age,5.7)+returns);
    }

    private static double pulse(double age,double center,double radius) {
        double t=Math.max(0,1-Math.abs(age-center)/radius);
        return t*t;
    }

    private static int drawColumn(StormInfusionVisuals.Painter p,Vec3[] spine,Vec3[][] forks,
                                   Vec3 cloudMotion,float power,double age,boolean firstPerson) {
        double lead=(NODES-1)*(1-Mth.clamp(age/.52,0,1));
        for(int i=1;i<NODES;i++){
            if(i<=lead)continue;
            float stroke=stroke(age,.38+.62*i/(NODES-1.0));
            if(stroke<.025f)continue;
            Vec3 a=spine[i-1].add(cloudMotion.scale((i-1)/(NODES-1.0)));
            Vec3 to=spine[i].add(cloudMotion.scale(i/(NODES-1.0)));
            Vec3 from=a.lerp(to,Math.max(0,lead-(i-1)));
            float brightness=stroke*cameraFade(p,from,to,firstPerson);
            double width=(.286+.138*power)*(1-.038*i);
            bolt(p,from,to,width,brightness);
        }
        int branches=0;
        for(int i=0;i<forks.length;i++){
            if(lead>3+i)continue;
            float stroke=stroke(age,.38+.62*(3+i)/(NODES-1.0));
            if(stroke<.025f)continue;
            Vec3[] fork=forks[i];
            Vec3 movement=cloudMotion.scale((3+i)/(NODES-1.0));
            branches++;
            for(int j=1;j<fork.length;j++){
                Vec3 a=fork[j-1].add(movement),b=fork[j].add(movement);
                double width=.145/(.56+j*.48);
                float fade=stroke*cameraFade(p,a,b,firstPerson);
                filament(p,a,b,width,fade*.81f,i%2==0);
            }
        }
        return branches;
    }

    /** Independent zigzag conductor from one cloud lobe to its posed wrist. */
    private static int drawArc(StormInfusionVisuals.Painter p,Arc arc,Vec3 origin,Vec3 palm,
                               Vec3 outward,Vec3 facing,double age,float power,boolean firstPerson) {
        if(age<=0)return -1;
        double cycle=(age+arc.phase)%4.6;
        double surge=pulse(cycle,1.9,1.55);
        double flutter=Math.sin(age*1.36+arc.phase)*.23;
        boolean prominent=arc.anchor%3==0;
        boolean distant=p.camera().distanceToSqr(origin)>36*36;
        double travel=Mth.clamp(age/.61,0,1)*ARC_SEGMENTS;
        double airGap=origin.y-palm.y;
        if(airGap<.30)return -1;
        double scale=Mth.clamp(airGap*.24,.34,1.20);
        double spread=Math.min(2.7,origin.subtract(palm).horizontalDistance()*.14);
        int branches=0;
        boolean drawn=false;
        Vec3 previous=origin;
        for(int i=1;i<=ARC_SEGMENTS && travel>i-1;i++){
            double u=i/(double)ARC_SEGMENTS, shape=i==ARC_SEGMENTS ? 0 : Math.sin(Math.PI*u)*scale;
            Vec3 next=i==ARC_SEGMENTS ? palm : origin.lerp(palm,u)
                    .add(outward.scale((arc.bank+arc.kink[i]*(1+flutter))*shape))
                    .add(facing.scale((arc.depth+arc.twist[i]*(1-flutter))*shape))
                    .add(0,arc.kink[i]*spread*shape*.62,0);
            Vec3 tip=previous.lerp(next,Math.min(1,travel-i+1));
            double wave=pulse(cycle,1.55+(1-u)*.90,1.37);
            float light=(float)((prominent?.68:.39)+.47*wave+.16*surge);
            light*=cameraFade(p,previous,tip,firstPerson);
            if(light>=.025f){
                double width=(prominent?.142:.082)*(1+.35*power+.34*wave)*(1-.48*u);
                int color=arc.indigo?INDIGO:BLUE;
                if(!distant)p.glow(previous,tip,width*3.25,color,light*.57f);
                if(prominent && !distant) {
                    // Split the long exterior runs with a stable, seeded elbow.
                    Vec3 direction=tip.subtract(previous);
                    double bend=Math.min(.31,direction.length()*.18)*Math.sin(arc.phase*13+i*4.29+flutter);
                    Vec3 mid=previous.lerp(tip,.44).add(direction.cross(p.camera().subtract(previous)).normalize().scale(bend));
                    channel(p,previous,mid,width,light,color,true);
                    channel(p,mid,tip,width*.93,light,color,true);
                } else channel(p,previous,tip,width,light,color,false);
                drawn=true;
                if(!distant && (i==2 || i==5 || i==7) && travel>=i){
                    double kick=(i==2?.88:.61)*scale*(1+spread*.54)*(arc.kink[i]>0?1:-1);
                    Vec3 kink=next.add(outward.scale(kick*.46)).add(facing.scale(arc.twist[i]*.35))
                            .add(0,-.25*scale,0);
                    Vec3 branch=kink.add(outward.scale(kick*.54)).subtract(facing.scale(arc.depth*.22))
                            .add(0,-.48*scale,0);
                    filament(p,next,kink,width*.59,light*.87f,arc.indigo);
                    filament(p,kink,branch,width*.41,light*.65f,arc.indigo);
                    branches++;
                }
            }
            previous=next;
        }
        return drawn ? branches : -1;
    }

    private static void channel(StormInfusionVisuals.Painter p,Vec3 a,Vec3 b,double width,float light,int color,boolean hot) {
        hairline(p,a,b,width,color,light*.83f);
        if(hot)hairline(p,a,b,width*.65,AZURE,light);
        hairline(p,a,b,width*.39,WHITE,Math.min(1,light*1.5f));
    }

    private static void filament(StormInfusionVisuals.Painter p,Vec3 a,Vec3 b,double width,
                                 float light,boolean indigo) {
        hairline(p,a,b,width*.85,indigo?INDIGO:BLUE,light*.74f);
        hairline(p,a,b,width*.31,WHITE,light*.86f);
    }

    private static boolean drawDelivery(StormInfusionVisuals.Painter p,Vec3 split,Vec3 palm,Vec3 outward,
                                     Vec3 facing,float power,double age,boolean firstPerson) {
        double progress=Mth.clamp((age-.52)/.36,0,1);
        if(progress<=0)return false;
        // Spread the limbs of the Y away from the head immediately. Tiny locations
        // are still animated so moving wrists receive the tip rather than a fixed world point.
        Vec3 first=split.lerp(palm,.26).add(outward.scale(.27)).add(facing.scale(.08));
        Vec3 second=split.lerp(palm,.58).add(outward.scale(.32)).add(facing.scale(.14));
        Vec3 third=split.lerp(palm,.81).add(outward.scale(.12)).subtract(facing.scale(.065));
        Vec3[] nodes={split,first,second,third,palm};
        boolean landed=false;
        for(int i=1;i<nodes.length;i++){
            double portion=progress*4-i+1;
            if(portion<=0)break;
            float stroke=stroke(age,.38*(1-i/4.0));
            if(stroke<.025f)continue;
            Vec3 a=nodes[i-1],b=a.lerp(nodes[i],Math.min(1,portion));
            double width=(.16+.075*power)*(1-.072*i);
            bolt(p,a,b,width,stroke*cameraFade(p,a,b,firstPerson));
            if(i==nodes.length-1 && portion>=1)landed=true;
        }
        return landed;
    }

    private static final Vec3 UP=new Vec3(0,1,0);

    private static void bolt(StormInfusionVisuals.Painter p,Vec3 a,Vec3 b,double width,float light) {
        discharge(p,a,b,width*.77,light,BLUE);
    }

    // Face the eye rather than a fixed world plane. Short overlapping ends seal the elbows.
    private static void hairline(StormInfusionVisuals.Painter p,Vec3 a,Vec3 b,double w,int rgb,float alpha) {
        if(alpha<.01f)return;
        Vec3 dir=b.subtract(a);
        Vec3 side=dir.cross(p.camera().subtract(a)).normalize().scale(w);
        Vec3 pad=dir.normalize().scale(Math.min(w*.48,.035));
        Vec3 start=a.subtract(pad),end=b.add(pad);
        p.quad(start.subtract(side),end.subtract(side),end.add(side),start.add(side),rgb,alpha,alpha);
    }

    private static void discharge(StormInfusionVisuals.Painter p,Vec3 a,Vec3 b,double w,float light,int tint) {
        if(light<.02f)return;
        Vec3 axis=b.subtract(a);
        double len=axis.length();
        if(len<.001)return;
        Vec3 side=axis.cross(p.camera().subtract(a)).normalize();
        double seed=a.x*3.12+a.y*5.83+a.z*1.317;
        int steps=p.camera().distanceToSqr(a)>32*32?2:5;
        // Broad penumbra behind a much thinner high-temperature core.
        p.glow(a,b,w*2.1,tint,light*.38f);
        p.light(a.lerp(b,.5),Math.min(1.1,.55+len*.22),1,0x65aeff,.21*light);
        Vec3 prev=a;
        for(int j=1;j<=steps;j++) {
            double u=j/(double)steps;
            double kink=Math.sin(seed+j*4.37)*Math.sin(u*Math.PI)*Math.min(.14,len*.095);
            Vec3 next=j==steps?b:a.lerp(b,u).add(side.scale(kink));
            double radius=w*(.86+.20*Math.sin(j*2.87+seed));
            hairline(p,prev,next,radius*1.18,tint,light*.68f);
            hairline(p,prev,next,radius*.73,AZURE,light*.97f);
            hairline(p,prev,next,radius*.48,WHITE,Math.min(1,light*1.52f));
            if(j==2 && steps>=3) {
                Vec3 wire=prev.lerp(next,.38).add(side.scale(kink*1.9));
                hairline(p,prev,wire,.009,WHITE,light*.8f);
                hairline(p,wire,next,.006,AZURE,light*.9f);
            }
            prev=next;
        }
    }

    // Short, forked leaders crawl along each moving cloud base. Their glow
    // travels with the tips and lingers behind, without a screen-wide flash.
    static void sheet(StormInfusionVisuals.Painter p,Vec3 root,double age,int index,int seed,double radius,float weight) {
        if(root.distanceToSqr(p.camera())>64*64)return;
        double time=age+index*2.45;
        double flash=pulse(time%8,3.1,2.35)+.55*pulse(time%8,5.2,1.3);
        int tint=index==0?0x898fff:0x579cff;
        p.cloudLight(root,radius,tint,weight*(.33+.61*flash));
        p.cloudLight(root,radius*.56,0x94e5ff,weight*(.27+.64*flash));
        int rays=root.distanceToSqr(p.camera())>32*32?3:7;
        for(int ray=0;ray<rays;ray++) {
            double t=(time+ray*3.71)%8;
            double angle=ray*2.4+seed*.31+Math.floor((time+ray*3.71)/8)*.55;
            Vec3 radial=new Vec3(Math.cos(angle),0,Math.sin(angle));
            Vec3 side=radial.cross(UP);
            double reach=radius*(.83+.11*Math.sin(ray*5.2));
            double travel=Math.min(1,t/2.9)*8;
            Vec3 prev=root.add(0,-.12,0);
            for(int j=1;j<=8 && j-1<travel;j++) {
                double u=j/8.;
                double kink=Math.sin(angle*11+j*8.49);
                Vec3 next=root.add(radial.scale(u*reach)).add(side.scale(reach*(.09*kink+.06*u)))
                        .add(0,-.14-.12*u+.07*Math.sin(j*2.74+angle),0);
                next=prev.lerp(next,Math.min(1,travel-j+1));
                float strength=(float)(weight*(.66+.34*flash)*fall(t,8)*(1-.36*u));
                p.glow(prev,next,.36,tint,strength*.58f);
                hairline(p,prev,next,.071,AZURE,strength);
                hairline(p,prev,next,.031,WHITE,strength*1.44f);
                if(j==4 || j==6) {
                    Vec3 end=next.add(side.scale(kink*radius*.21)).add(radial.scale(radius*.075)).add(0,-.23,0);
                    hairline(p,next,end,.032,0x98daff,strength);
                }
                prev=next;
            }
            p.cloudLight(prev,radius*.32,0x85caff,weight*fall(t,8)*.66);
        }
    }

    // Contact is in posed palm space. A short fan of sparks and the contracting
    // corona make the direction of energy transfer readable even between strikes.
    private static void harvest(StormInfusionVisuals.Painter p,Vec3 palm,Vec3 out,double age,float power,boolean first) {
        if(age>7.3 || palm.distanceToSqr(p.camera())<.20)return;
        double t=age-.82;
        float light=(float)(power*(.31+.69*Math.exp(-t*.42)+.40*pulse(t,3.4,1.1)))*(first?.24f:1);
        Vec3 forward=out.cross(UP);
        Vec3 view=p.camera().subtract(palm).normalize();
        Vec3 across=view.cross(UP).normalize();
        if(across.lengthSqr()<.1)across=out;
        Vec3 vertical=across.cross(view).normalize();
        p.light(palm,1.64,1,0x67baff,light*.94);
        p.light(palm,.64,1,0x83f3ff,light*1.52);
        p.light(palm,.30,1,WHITE,light*2.5);
        p.light(palm,1.66,.037,WHITE,light*1.4);
        for(int j=0;j<6;j++) {
            double a=j*Math.PI/6;
            Vec3 ray=across.scale(Math.cos(a)).add(vertical.scale(Math.sin(a)));
            double size=(j==0?1.45:.52)*(.66+.34*light);
            Vec3 d=ray.scale(size);
            p.glow(palm.subtract(d),palm.add(d),j==0?.044:.16,AZURE,light*.34f);
            p.glow(palm.subtract(d.scale(.48)),palm.add(d.scale(.48)),.075,WHITE,light*.5f);
        }
        if(first || palm.distanceToSqr(p.camera())>32*32)return;
        for(int i=0;i<18;i++) {
            double u=(t*.175+i*.618)%1;
            double a=i*2.4+u*1.62;
            Vec3 ray=out.scale(.72+.61*Math.cos(a)).add(forward.scale(Math.sin(a)));
            double reach=u*(.94+.46*Math.sin(i*5));
            Vec3 spark=palm.add(ray.scale(reach)).add(0,u*(Math.cos(i*7.5)*.92-.48*u),0);
            Vec3 end=spark.add(ray.scale(.05+.17*u)).add(0,-.075*u,0);
            hairline(p,spark,end,.009+u*.008,i%3==0?AZURE:WHITE,(float)((1-u*u)*light));
        }
    }


    private static Vec3 horizontal(Vec3 direction) {
        Vec3 f=new Vec3(direction.x,0,direction.z).normalize();
        return f.lengthSqr()<.1?FORWARD:f;
    }

    private static double fall(double t,double life) {
        return Math.pow(Mth.clamp(1-t/life,0,1),.72);
    }

    private static float cameraFade(StormInfusionVisuals.Painter p,Vec3 a,Vec3 b,boolean firstPerson) {
        if(!firstPerson)return 1;
        double distance=Math.sqrt(Math.min(a.distanceToSqr(p.camera()),b.distanceToSqr(p.camera())));
        return (float)(.79*Mth.clamp((distance-.88)/2.6,0,1));
    }

    private static double signed(SplittableRandom rng) { return rng.nextDouble()*2-1; }
}
