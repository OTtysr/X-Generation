package dev.xgeneration.storm;

import com.mojang.blaze3d.platform.NativeImage;
import com.mojang.blaze3d.systems.RenderSystem;
import com.mojang.blaze3d.vertex.VertexBuffer;
import dev.xgeneration.XGeneration;
import java.io.IOException;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import net.minecraft.client.Minecraft;
import net.minecraft.client.multiplayer.ClientLevel;
import net.minecraft.client.player.AbstractClientPlayer;
import net.minecraft.client.renderer.ShaderInstance;
import net.minecraft.client.renderer.texture.DynamicTexture;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.server.packs.resources.ResourceManager;
import net.minecraft.server.packs.resources.ResourceManagerReloadListener;
import net.minecraft.util.Mth;
import net.minecraft.world.phys.Vec3;
import net.minecraftforge.api.distmarker.Dist;
import net.minecraftforge.client.event.ClientPlayerNetworkEvent;
import net.minecraftforge.client.event.RegisterClientReloadListenersEvent;
import net.minecraftforge.event.TickEvent;
import net.minecraftforge.eventbus.api.SubscribeEvent;
import net.minecraftforge.fml.common.Mod;
import org.joml.Matrix4f;

/** Move existing connected islands in the vanilla cloud pass, using its VBO, shader and fog. */
@Mod.EventBusSubscriber(modid=XGeneration.ID,value=Dist.CLIENT)
public final class StormRechargeCloud {
    private static final ResourceLocation TEXTURE=ResourceLocation.tryParse("minecraft:textures/environment/clouds.png");
    // LevelRenderer.renderClouds/buildClouds in 1.20.1. These are UV units, not texture pixels.
    private static final double PERIOD=256*12, OFFSET_Z=.33f*12;
    private static final int ARRIVAL=Storm.RECHARGE_WARMUP, SKY_FADE=22, MAX_SHIFTS=12;
    private static Mask mask;
    private static ClientLevel level;
    private static final List<Source> active=new ArrayList<>();
    private static final Map<Integer,Shift> shifts=new LinkedHashMap<>();
    private static long coverEnded=-1;
    private static float coverPeak;
    private static DynamicTexture stationary;
    private static boolean dirty;

    private StormRechargeCloud() {}

    @Mod.EventBusSubscriber(modid=XGeneration.ID,value=Dist.CLIENT,bus=Mod.EventBusSubscriber.Bus.MOD)
    public static final class Reload {
        @SubscribeEvent
        public static void register(RegisterClientReloadListenersEvent event) {
            event.registerReloadListener((ResourceManagerReloadListener)StormRechargeCloud::reload);
        }
    }

    private static void reload(ResourceManager resources) {
        clear();
        mask=null;
        try(var stream=resources.open(TEXTURE);var image=NativeImage.read(stream)) {
            if(image.getWidth()<=1024 && image.getHeight()<=1024)mask=new Mask(image);
        } catch(IOException ignored) {
            // Leave the renderer untouched when the pack has no readable cloud layer.
        }
    }

    /** Flood fill wraps across the texture seam. Each non-empty cell belongs to exactly one pass. */
    private static final class Mask {
        final int width,height;
        final int[] rgba,region;
        final double w,h;
        final int[] sizes;
        Mask(NativeImage image) {
            width=image.getWidth();
            height=image.getHeight();
            w=PERIOD/width;h=PERIOD/height;
            rgba=new int[width*height];
            region=new int[rgba.length];
            sizes=new int[rgba.length+1];
            int[] queue=new int[rgba.length];
            for(int i=0;i<rgba.length;i++) rgba[i]=image.getPixelRGBA(i%width,i/width);
            int id=0;
            for(int i=0;i<rgba.length;i++) {
                if(!available(i))continue;
                int end=visit(i,++id,queue,0);
                for(int head=0;head<end;head++) {
                    int k=queue[head];
                    end=visit(k%width==0?k+width-1:k-1,id,queue,end);
                    end=visit(k%width==width-1?k-width+1:k+1,id,queue,end);
                    end=visit((k+width)%rgba.length,id,queue,end);
                    end=visit(Math.floorMod(k-width,rgba.length),id,queue,end);
                }
                sizes[id]=end;
            }
        }

        boolean available(int k) { return region[k]==0 && (rgba[k]>>>24)>=32; }

        int visit(int k,int id,int[] queue,int end) {
            if(available(k)) { region[k]=id;queue[end++]=k; }
            return end;
        }

        int region(int x,int z) {
            return region[Math.floorMod(z,height)*width+Math.floorMod(x,width)];
        }

        DynamicTexture layer(int id) {
            var tile=new NativeImage(width,height,false);
            boolean[] moved=new boolean[sizes.length];
            if(id==0) for(int regionId:shifts.keySet())moved[regionId]=true;
            for(int i=0;i<rgba.length;i++) {
                boolean keep=id==0?!moved[region[i]]:region[i]==id;
                tile.setPixelRGBA(i%width,i/width,keep?rgba[i]:0);
            }
            return new DynamicTexture(tile);
        }
    }

    static double drift(float pt) { return (Minecraft.getInstance().levelRenderer.getTicks()+pt)*.03f; }

    private static float smooth(float x) {
        float u=Mth.clamp(x,0,1);
        return u*u*(3-2*u);
    }

    private static double cloudY() { return level.effects().getCloudHeight()+.33; }

    /** A displaced native island. Its offset stays in the wrapping vanilla cloud frame. */
    private static final class Shift {
        final int id;
        final DynamicTexture texture;
        final Vec3 nativeTile;
        Vec3 from=Vec3.ZERO, to=Vec3.ZERO;
        long started;

        Shift(Candidate chosen,double wind) {
            id=chosen.id;
            texture=mask.layer(id);
            nativeTile=chosen.original.add(wind,0,0);
        }

        Vec3 offset(float pt) {
            float progress=smooth((level.getGameTime()-started+pt)/ARRIVAL);
            return from.lerp(to,progress);
        }

        void move(Vec3 target) {
            from=offset(0);
            to=target;
            started=level.getGameTime();
        }

        void park() { from=to=offset(0); }
    }

    private record Candidate(int id,Vec3 original,double score) {}
    private record Bank(int id,Vec3 original,Vec3 initialOffset,Shift moved) {}

    private static Vec3 offset(int id,float pt) {
        Shift moved=shifts.get(id);
        return moved==null?Vec3.ZERO:moved.offset(pt);
    }

    private static Vec3 originalTile(int x,int z,double wind) {
        return new Vec3((x+.5)*mask.w-wind,cloudY(),(z+.5)*mask.h-OFFSET_Z);
    }

    /** Whether the actual composed cloud texture has coverage, including relocated islands. */
    static boolean cloudAbove(double x,double z,float pt) {
        return level!=null && mask!=null && covering(x,z,pt)!=null;
    }

    /** Coverage in the stationary (unshifted) layer at the current vanilla drift phase. */
    static boolean nativeCloudAbove(double x,double z,float pt) {
        if(level==null || mask==null)return false;
        int id=mask.region(Mth.floor((x+drift(pt))/mask.w),Mth.floor((z+OFFSET_Z)/mask.h));
        return id!=0 && !shifts.containsKey(id);
    }

    static int shiftedCount() { return shifts.size(); }

    private static Candidate covering(double x,double z,float pt) {
        double wind=drift(pt);
        int tx=Mth.floor((x+wind)/mask.w),tz=Mth.floor((z+OFFSET_Z)/mask.h);
        int region=mask.region(tx,tz);
        if(region!=0 && !shifts.containsKey(region))
            return new Candidate(region,originalTile(tx,tz,wind),0);
        for(var moved:shifts.values()) {
            Vec3 displacement=moved.offset(pt);
            tx=Mth.floor((x-displacement.x+wind)/mask.w);
            tz=Mth.floor((z-displacement.z+OFFSET_Z)/mask.h);
            if(mask.region(tx,tz)==moved.id)
                return new Candidate(moved.id,originalTile(tx,tz,wind),0);
        }
        return null;
    }

    static final class Source {
        final AbstractClientPlayer caster;
        final double startWind;
        final List<Bank> banks=new ArrayList<>();
        final long started;
        final boolean usedOverhead;
        boolean rendered;

        Source(AbstractClientPlayer player) {
            caster=player;
            started=level.getGameTime();
            startWind=drift(0);
            Vec3 center=new Vec3(player.getX(),cloudY(),player.getZ());
            Candidate overhead=covering(center.x,center.z,0);
            usedOverhead=overhead!=null;
            if(usedOverhead) {
                // One real cloud is sufficient. Nothing is moved or masked out for an overhead hit.
                banks.add(new Bank(overhead.id,overhead.original,offset(overhead.id,0),null));
                return;
            }
            Vec3 front=Vec3.directionFromRotation(0,player.getYRot());
            Vec3 side=new Vec3(front.z,0,-front.x);
            select(center,Vec3.ZERO);
            select(center,side.scale(-8.6).add(front.scale(4)));
            select(center,side.scale(8.6).add(front.scale(4)));
        }

        private void select(Vec3 center,Vec3 sector) {
            boolean[] used=new boolean[mask.sizes.length];
            for(Source other:active)for(Bank b:other.banks)used[b.id]=true;
            for(Bank b:banks)used[b.id]=true;
            Candidate selected=shifts.size()<MAX_SHIFTS
                    ? search(center,sector,0,Vec3.ZERO,used,null) : null;
            for(Shift moved:shifts.values())if(!used[moved.id])
                selected=search(center,sector,moved.id,moved.offset(0),used,selected);

            // Bounded texture count without dropping or teleporting any old bank. If
            // the local region has no available parked island, move the closest periodic
            // copy of an existing parked island instead of freeing its displacement.
            if(selected==null && shifts.size()>=MAX_SHIFTS) {
                for(Shift moved:shifts.values())if(!used[moved.id]) {
                    Vec3 shift=moved.offset(0);
                    Vec3 nativeOrigin=moved.nativeTile.add(-startWind,0,0);
                    nativeOrigin=nativeOrigin.add(
                            PERIOD*Math.rint((center.x-shift.x-nativeOrigin.x)/PERIOD),0,
                            PERIOD*Math.rint((center.z-shift.z-nativeOrigin.z)/PERIOD));
                    double distance=nativeOrigin.add(shift).distanceTo(center);
                    if(selected==null || distance<selected.score)
                        selected=new Candidate(moved.id,nativeOrigin,distance);
                }
            }
            if(selected==null)return;
            Shift motion=shifts.get(selected.id);
            if(motion==null) {
                motion=new Shift(selected,startWind);
                shifts.put(motion.id,motion);
                dirty=true;
            }
            Vec3 start=motion.offset(0);
            motion.move(center.add(sector).subtract(selected.original).multiply(1,0,1));
            banks.add(new Bank(motion.id,selected.original,start,motion));
        }

        private Candidate search(Vec3 center,Vec3 sector,int only,Vec3 shift,boolean[] used,Candidate best) {
            int x0=Mth.floor((center.x-shift.x+startWind)/mask.w);
            int z0=Mth.floor((center.z-shift.z+OFFSET_Z)/mask.h);
            int rx=(int)Math.ceil(210/mask.w),rz=(int)Math.ceil(210/mask.h);
            Vec3 direction=sector.normalize();
            double bestScore=best==null?Double.POSITIVE_INFINITY:best.score;
            for(int z=z0-rz;z<=z0+rz;z++)for(int x=x0-rx;x<=x0+rx;x++) {
                int id=mask.region(x,z);
                if(id==0 || used[id] || (only==0?shifts.containsKey(id):id!=only))continue;
                Vec3 original=originalTile(x,z,startWind);
                Vec3 delta=original.add(shift).subtract(center);
                double score=delta.length()-38*delta.normalize().dot(direction)
                        +Math.min(100,Math.sqrt(mask.sizes[id]*mask.w*mask.h)*.62);
                if(score<bestScore) {
                    bestScore=score;
                    best=new Candidate(id,original,score);
                }
            }
            return best;
        }

        private float weight(float pt) {
            return smooth((level.getGameTime()-started+pt)/ARRIVAL);
        }

        private Vec3 center(Bank b,float pt) {
            return b.original.add(startWind-drift(pt),0,0).add(offset(b.id,pt));
        }

        Vec3[] origins(float pt) {
            if(banks.isEmpty())return new Vec3[0];
            int perBank=usedOverhead?24:8;
            Vec3[] roots=new Vec3[1+perBank*banks.size()];
            roots[0]=center(banks.get(0),pt);
            for(int i=0;i<banks.size();i++) {
                Vec3 base=center(banks.get(i),pt);
                // Distribute all roots inside actual opaque texels, including the single
                // reused tile case, without drawing any extra cloud geometry.
                for(int j=0;j<perBank;j++) {
                    double a=j*2.399963+i*1.67;
                    double radius=.43*Math.sqrt((j+1)/(double)perBank);
                    roots[1+i*perBank+j]=base.add(Math.cos(a)*mask.w*radius,0,Math.sin(a)*mask.h*radius);
                }
            }
            return roots;
        }

        boolean onCloud(Vec3 point,float pt) {
            double wind=drift(pt);
            for(Bank bank:banks) {
                Vec3 local=point.subtract(offset(bank.id,pt));
                if(Math.abs(local.y-bank.original.y)<.015 && mask.region(
                        Mth.floor((local.x+wind)/mask.w),Mth.floor((local.z+OFFSET_Z)/mask.h))==bank.id)return true;
            }
            return false;
        }

        boolean renderedThisFrame() { return rendered && level==Minecraft.getInstance().level; }

        double approach(float pt) {
            double moved=0;
            for(Bank b:banks)if(b.moved!=null)moved+=offset(b.id,pt).distanceTo(b.initialOffset);
            return moved;
        }

        void park() { for(Bank b:banks)if(b.moved!=null)b.moved.park(); }
    }

    static Source find(AbstractClientPlayer caster) {
        for(Source source:active)if(source.caster==caster)return source;
        return null;
    }

    // The clouds light up during the approach, before the first energy pulse.
    static void illuminate(StormInfusionVisuals.Painter p,float pt) {
        if(mask==null || level==null)return;
        double span=Math.min(5.6,Math.min(mask.w,mask.h)*.46);
        for(Source source:active) {
            if(!source.renderedThisFrame())continue;
            float weight=source.weight(pt);
            if(weight<.04f)continue;
            double age=level.getGameTime()-source.started+pt;
            for(int i=0;i<source.banks.size();i++) {
                Bank bank=source.banks.get(i);
                StormRechargeFx.sheet(p,source.center(bank,pt),age,i,bank.id,span,weight);
            }
        }
    }

    private static float fadingCover(float pt) {
        if(level==null || coverEnded<0)return 0;
        return coverPeak*(1-smooth((level.getGameTime()-coverEnded+pt)/SKY_FADE));
    }

    static float cover(float pt) {
        float cover=fadingCover(pt);
        for(Source source:active)cover=Math.max(cover,source.weight(pt));
        return cover;
    }

    private static void clear() {
        for(Shift moved:shifts.values())moved.texture.close();
        shifts.clear();
        active.clear();
        if(stationary!=null)stationary.close();
        stationary=null;
        dirty=false;
        coverEnded=-1;
        coverPeak=0;
        level=null;
    }

    @SubscribeEvent
    public static void logout(ClientPlayerNetworkEvent.LoggingOut event) { clear(); }

    @SubscribeEvent
    public static void nativeFrame(TickEvent.RenderTickEvent event) {
        if(event.phase==TickEvent.Phase.START)
            for(Source source:active)source.rendered=false;
    }

    @SubscribeEvent
    public static void tick(TickEvent.ClientTickEvent event) {
        if(event.phase!=TickEvent.Phase.END)return;
        var mc=Minecraft.getInstance();
        if(mc.level!=level) { clear();level=mc.level; }
        if(level==null || mask==null || mc.player==null || mc.isPaused()
                || !Float.isFinite(level.effects().getCloudHeight()))return;
        long now=level.getGameTime();
        for(var it=active.iterator();it.hasNext();) {
            Source source=it.next();
            if(!StormControls.rechargeAction(source.caster) || source.caster.isRemoved()
                    || mc.player.distanceToSqr(source.caster)>80*80) {
                coverPeak=Math.max(fadingCover(0),source.weight(0));
                coverEnded=now;
                source.park();
                it.remove();
            }
        }
        gather(mc.player,mc.player);
        for(var player:level.players())if(player!=mc.player)gather(player,mc.player);
        if(dirty) {
            if(stationary!=null)stationary.close();
            stationary=shifts.isEmpty()?null:mask.layer(0);
            dirty=false;
        }
    }

    private static void gather(AbstractClientPlayer caster,AbstractClientPlayer viewer) {
        // Keep the same real sky banks from the first ascent tick through hovering.
        if(!StormControls.rechargeAction(caster) || caster.distanceToSqr(viewer)>72*72
                || find(caster)!=null || active.size()>=3)return;
        Source source=new Source(caster);
        if(!source.banks.isEmpty())active.add(source);
    }

    /** Called for both vanilla depth and color passes. Only the horizontal model transform changes. */
    public static void draw(VertexBuffer buffer,Matrix4f model,Matrix4f projection,ShaderInstance shader,float pt) {
        if(level!=Minecraft.getInstance().level || StormInfusionVisuals.isShadowPass()) {
            buffer.drawWithShader(model,projection,shader);
            return;
        }
        if(stationary==null) {
            buffer.drawWithShader(model,projection,shader);
        } else {
            int previous=RenderSystem.getShaderTexture(0);
            try {
                RenderSystem.setShaderTexture(0,stationary.getId());
                buffer.drawWithShader(model,projection,shader);
                for(Shift moved:shifts.values()) {
                    Vec3 displaced=moved.offset(pt);
                    Matrix4f shifted=new Matrix4f(model).translate((float)(displaced.x/12),0,(float)(displaced.z/12));
                    RenderSystem.setShaderTexture(0,moved.texture.getId());
                    buffer.drawWithShader(shifted,projection,shader);
                }
            } finally {
                RenderSystem.setShaderTexture(0,previous);
            }
        }
        for(Source source:active)source.rendered=true;
    }
}
