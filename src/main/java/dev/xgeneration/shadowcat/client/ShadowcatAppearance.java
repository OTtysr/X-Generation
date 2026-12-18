package dev.xgeneration.shadowcat.client;

import com.mojang.blaze3d.vertex.PoseStack;
import com.mojang.blaze3d.vertex.VertexConsumer;
import dev.xgeneration.shadowcat.Shadowcat;
import java.util.IdentityHashMap;
import java.util.Map;
import java.util.WeakHashMap;
import net.minecraft.client.Minecraft;
import net.minecraft.client.multiplayer.ClientLevel;
import net.minecraft.client.player.AbstractClientPlayer;
import net.minecraft.client.renderer.MultiBufferSource;
import net.minecraft.client.renderer.RenderType;
import net.minecraft.client.renderer.Sheets;
import net.minecraft.core.BlockPos;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.util.Mth;
import net.minecraft.world.entity.EquipmentSlot;
import net.minecraft.world.item.ArmorItem;
import net.minecraft.world.phys.AABB;
import net.minecraft.world.phys.Vec3;
import net.minecraftforge.client.ForgeHooksClient;
import net.minecraftforge.client.model.pipeline.VertexConsumerWrapper;
import org.joml.Matrix4f;

/** Material change on the existing animated player skin, not a duplicate model or invisibility flag. */
public final class ShadowcatAppearance {
    private static final Map<AbstractClientPlayer,Fade> FADES = new WeakHashMap<>();
    private static final EquipmentSlot[] ARMOR = { EquipmentSlot.HEAD, EquipmentSlot.CHEST, EquipmentSlot.LEGS, EquipmentSlot.FEET };
    private static final class Fade {
        float prev, now, prevContact, contact, nx, nz;
        boolean touching;
    }
    private ShadowcatAppearance() {}
    static void reset() { FADES.clear(); }
    static void update(ClientLevel world) {
        for (var p:world.players()) {
            boolean active=Shadowcat.active(p);
            Fade f=FADES.get(p);
            if (!active && f==null) continue;
            if(f==null) {
                f=new Fade();
                float a=p.yBodyRot*Mth.DEG_TO_RAD;
                f.nx=-Mth.sin(a); f.nz=Mth.cos(a);
                FADES.put(p,f);
            }
            f.prev=f.now; f.prevContact=f.contact;
            f.now=Mth.approach(f.now,active?1:0,.125f);
            boolean touching=false;
            if (active) {
                var body=p.getBoundingBox();
                // Keep floors outside this probe; only an approaching side wall should start a contact wave.
                var near=new AABB(body.minX-.09,body.minY+.15,body.minZ-.09,
                                  body.maxX+.09,body.maxY-.08,body.maxZ+.09);
                Vec3 center=null; double best=Double.MAX_VALUE;
                for (var shape:world.getBlockCollisions(null,near)) {
                    if (shape.isEmpty()) continue;
                    var c=shape.bounds().getCenter();
                    double d=c.distanceToSqr(p.getX(),near.getCenter().y,p.getZ());
                    if(d<best) {best=d;center=c;}
                }
                touching=center!=null;
                if (touching && !f.touching) {
                    double dx=center.x-p.getX(),dz=center.z-p.getZ(),len=Math.sqrt(dx*dx+dz*dz);
                    if(len>.05) { f.nx=(float)(dx/len);f.nz=(float)(dz/len); }
                }
            }
            f.touching=touching;
            f.contact=Mth.approach(f.contact,touching?1:0,.15f);
            if (!active && f.prev<=0 && f.now<=0) FADES.remove(p);
        }
        FADES.keySet().removeIf(p->p.isRemoved() || p.level()!=world);
    }
    private static float smooth(float x) { x=Mth.clamp(x,0,1); return x*x*(3-2*x); }

    /** Only replace known ordinary materials; GUI text, glint, outlines, and unrelated shader passes stay native. */
    public static MultiBufferSource material(AbstractClientPlayer p,PoseStack pose,float partial,MultiBufferSource src,boolean hand) {
        var f=FADES.get(p);
        if(f==null) return src;
        float v=Mth.lerp(partial,f.prev,f.now), c=Mth.lerp(partial,f.prevContact,f.contact);
        if(v<.001f) return src;
        var map=new IdentityHashMap<RenderType,RenderType>();
        mapTexture(map,p.getSkinTextureLocation());
        if(hand && p.getItemBySlot(EquipmentSlot.CHEST).getItem() instanceof dev.xgeneration.shadowcat.ShadowcatSuits.Piece suit)
            mapTexture(map,ResourceLocation.parse(ShadowcatSuitClient.texture(suit.style,p,EquipmentSlot.CHEST)));
        if(!hand) {
            if (p.getCloakTextureLocation()!=null) mapTexture(map,p.getCloakTextureLocation());
            for (var slot:ARMOR) {
                var stack=p.getItemBySlot(slot);
                if (!(stack.getItem() instanceof ArmorItem armor)) continue;
                var name=ResourceLocation.tryParse(armor.getMaterial().getName());
                if (name==null) continue;
                int layer=slot==EquipmentSlot.LEGS?2:1;
                for (String type:new String[]{null,"overlay"}) {
                    String path=name.getNamespace()+":textures/models/armor/"+name.getPath()+"_layer_"+layer+(type==null?"":"_"+type)+".png";
                    var res=ResourceLocation.tryParse(ForgeHooksClient.getArmorTexture(p,stack,path,slot,type));
                    if(res!=null) mapTexture(map,res);
                }
            }
            map.put(Sheets.cutoutBlockSheet(),Sheets.translucentItemSheet());
            map.put(Sheets.translucentItemSheet(),Sheets.translucentItemSheet());
        }
        var inv=new Matrix4f(pose.last().pose()).invert();
        // Project already-transformed vertices back into a stable entity-relative contact plane once per draw.
        float x=f.nx,z=f.nz;
        float px=inv.m00()*x+inv.m02()*z, py=inv.m10()*x+inv.m12()*z,
              pz=inv.m20()*x+inv.m22()*z,offset=inv.m30()*x+inv.m32()*z;
        return type-> {
            var newType=map.get(type);
            if(newType==null) return src.getBuffer(type);
            return new Tint(src.getBuffer(newType),v,c,px,py,pz,offset,hand);
        };
    }
    private static void mapTexture(IdentityHashMap<RenderType,RenderType> m,ResourceLocation id) {
        var tr=RenderType.entityTranslucent(id);
        m.put(RenderType.entitySolid(id),tr);m.put(RenderType.entityCutout(id),tr);
        m.put(RenderType.entityCutoutNoCull(id),tr);m.put(RenderType.entityCutoutNoCullZOffset(id),tr);
        m.put(RenderType.armorCutoutNoCull(id),tr);m.put(RenderType.entityTranslucentCull(id),tr);
        m.put(tr,tr);
    }
    private static final class Tint extends VertexConsumerWrapper {
        final float amount,contact,nx,ny,nz,offset; final boolean hand;
        float at;
        Tint(VertexConsumer parent,float amount,float contact,float nx,float ny,float nz,float offset,boolean hand) {
            super(parent);this.amount=amount;this.contact=contact;this.nx=nx;this.ny=ny;this.nz=nz;this.offset=offset;this.hand=hand;
        }
        float position(float x,float y,float z) {
            return hand?.55f:Mth.clamp(.5f+1.05f*(x*nx+y*ny+z*nz+offset),0,1);
        }
        float alpha(float u) {
            float wave=smooth(amount*1.8f-(1-u)*.8f);
            float seam=smooth(contact*1.65f-(1-u)*.65f);
            return 1-wave*(.40f+.27f*seam);
        }
        @Override public void vertex(float x,float y,float z,float r,float g,float b,float a,float u,float v,
                int overlay,int light,float normalX,float normalY,float normalZ) {
            float alpha=alpha(position(x,y,z)),k=1-alpha;
            parent.vertex(x,y,z,r*(1-.08f*k),g*(1-.18f*k),Math.min(1,b+.06f*k),a*alpha,u,v,overlay,light,normalX,normalY,normalZ);
        }
        @Override public VertexConsumer vertex(double x,double y,double z) {
            at=position((float)x,(float)y,(float)z);parent.vertex(x,y,z);return this;
        }
        @Override public VertexConsumer color(int r,int g,int b,int a) {
            float alpha=alpha(at),k=1-alpha;
            parent.color(Math.round(r*(1-.08f*k)),Math.round(g*(1-.18f*k)),Math.min(255,b+Math.round(15*k)),Math.round(a*alpha));
            return this;
        }
    }
}
