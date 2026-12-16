package dev.xgeneration.feral;

import com.mojang.blaze3d.vertex.PoseStack;
import com.mojang.blaze3d.vertex.VertexConsumer;
import dev.xgeneration.XGeneration;
import java.util.Map;
import java.util.WeakHashMap;
import net.minecraft.client.model.PlayerModel;
import net.minecraft.client.model.geom.ModelPart;
import net.minecraft.client.player.AbstractClientPlayer;
import net.minecraft.client.renderer.MultiBufferSource;
import net.minecraft.client.renderer.RenderType;
import net.minecraft.client.renderer.entity.layers.RenderLayer;
import net.minecraft.client.renderer.entity.player.PlayerRenderer;
import net.minecraft.client.renderer.texture.OverlayTexture;
import net.minecraft.util.Mth;
import net.minecraft.world.entity.EquipmentSlot;
import net.threetag.palladium.power.PowerUtil;

final class FeralWounds extends RenderLayer<AbstractClientPlayer, PlayerModel<AbstractClientPlayer>> {
    private static final RenderType DECAL = RenderType.entityTranslucent(XGeneration.id("textures/misc/feral_pixel.png"));
    private static final float PIXEL = .75f, INSET = .018f;
    private static final String[] CUT = {
        "   x ",
        "  xX ",
        " xXXx",
        " xXo ",
        "xXx  ",
        " x   "
    };
    private static final String[] RIBS = {
        " xxxxxxx ",
        "xXXBoBXXx",
        "xXBBoBBXx",
        "xXXBoBXXx",
        "xXBBoBBXx",
        "xXXBoBXXx",
        "xXBBoBBXx",
        " xXXoXXx ",
        "  xXXXx  ",
        "   xxx   "
    };
    private static final String[] LONG_BONE = {
        "  x  ",
        " xBX ",
        "xXBxx",
        "xXBX ",
        "xXBox",
        "xXBxx",
        " xBBx",
        "  xx "
    };
    private static final String[] BRUISE = {
        "  xx ",
        " xXxx",
        "xXXox",
        "xXoXx",
        " xxx "
    };
    private static final String[] SCRAPE={"    xx","  xXX "," xXx  ","xx    "};
    private static final String[] BACK_CUTS={
        "  x    "," xXx   ","xXox x "," xXxxXx","  xxxo ","   xXx ","  xXx  ","   x   "
    };
    private static final String[] FLANK={
        "   x","  xX"," xXo"," xXx","xXx "," xX "," xx "
    };
    private static final String[] BACK_BONE={
        "  x    "," xXx x ","xXBxXx ","xXoBBXx"," xBBoXx","  XXBx "," xXxX  ","  xx   "
    };
    private final Map<AbstractClientPlayer, Animation> bruises = new WeakHashMap<>();
    private final Map<AbstractClientPlayer, Animation> animations = new WeakHashMap<>();

    FeralWounds(PlayerRenderer renderer) {
        super(renderer);
    }

    @Override
    public void render(PoseStack pose, MultiBufferSource buffers, int light, AbstractClientPlayer player,
                       float walk, float amount, float partial, float age, float yaw, float pitch) {
        if (!player.isAlive() || player.isSpectator() || !PowerUtil.hasPower(player, FeralImplants.POWER)) {
            animations.remove(player);
            bruises.remove(player);
            return;
        }
        if (player.isInvisible()) return;

        float missing = Math.max(0, player.getMaxHealth() - player.getHealth());
        float fall=Math.min(missing,FeralImpact.visual(player.getUUID()));
        renderFall(pose,buffers,light,player,age,fall);
        missing=FeralImpact.otherMissing(missing,fall);
        float remaining=missing;
        float severity = severity(missing, player.getMaxHealth());
        Animation a = animations.computeIfAbsent(player, ignored -> new Animation(remaining, severity, age));
        a.update(missing, severity, age);
        float hit = FeralBurn.hit(player.getUUID());
        if (FeralDowned.isDown(player) && hit > 0) a.flash = Math.max(a.flash,hit);
        if (a.open <= .002f) return;

        var model = getParentModel();
        var mesh = buffers.getBuffer(DECAL);
        int pigment = FeralClient.pigment(player);
        float outerArm=FeralWoundFace.armOutside("slim".equals(player.getModelName()));
        if (player.getItemBySlot(EquipmentSlot.CHEST).isEmpty()) {
            wound(pose, mesh, light, model.body, RIBS, -.15f, 5.25f, -2.31f, a, 0f, true, pigment);
            wound(pose, mesh, light, model.rightArm, LONG_BONE, -.7f, 4.35f, -2.32f, a, .12f, false, pigment);
            wound(pose, mesh, light, model.leftArm, LONG_BONE, .7f, 6.1f, -2.32f, a, .23f, true, pigment);
            wound(pose,mesh,light,model.body,BACK_BONE,FeralWoundFace.BACK,.85f,5.65f,-2.32f,a,0f,false,pigment);
            wound(pose,mesh,light,model.body,FLANK,FeralWoundFace.SIDE_NEGATIVE_X,-.12f,7.9f,-4.32f,a,.14f,false,pigment);
            wound(pose,mesh,light,model.body,FLANK,FeralWoundFace.SIDE_POSITIVE_X,.15f,5.4f,-4.32f,a,.22f,true,pigment);
            wound(pose,mesh,light,model.rightArm,FLANK,FeralWoundFace.SIDE_NEGATIVE_X,.1f,4.85f,-outerArm,a,0f,true,pigment);
            wound(pose,mesh,light,model.leftArm,FLANK,FeralWoundFace.SIDE_POSITIVE_X,-.2f,6.4f,-outerArm,a,.04f,false,pigment);
            wound(pose,mesh,light,model.rightArm,FLANK,FeralWoundFace.BACK,.83f,5.85f,-2.32f,a,.13f,true,pigment);
            wound(pose,mesh,light,model.leftArm,SCRAPE,FeralWoundFace.BACK,-.88f,6.8f,-2.32f,a,.24f,false,pigment);
        }
        if (player.getItemBySlot(EquipmentSlot.HEAD).isEmpty()) {
            wound(pose, mesh, light, model.head, CUT, 2.05f, -3.5f, -4.56f, a, .32f, false, pigment);
            wound(pose, mesh, light, model.head, BRUISE, -2.1f, -5.5f, -4.56f, a, .6f, true, pigment);
            wound(pose,mesh,light,model.head,CUT,FeralWoundFace.SIDE_NEGATIVE_X,.9f,-4.25f,-4.56f,a,.27f,true,pigment);
            wound(pose,mesh,light,model.head,BRUISE,FeralWoundFace.SIDE_POSITIVE_X,-.9f,-4.1f,-4.56f,a,.34f,false,pigment);
            wound(pose,mesh,light,model.head,SCRAPE,FeralWoundFace.BACK,1.15f,-4.25f,-4.56f,a,.41f,true,pigment);
        }
        if (player.getItemBySlot(EquipmentSlot.LEGS).isEmpty()) {
            wound(pose, mesh, light, model.rightLeg, LONG_BONE, -.15f, 5.1f, -2.32f, a, .2f, true, pigment);
            wound(pose, mesh, light, model.leftLeg, BRUISE, .1f, 3.35f, -2.32f, a, .4f, false, pigment);
            wound(pose,mesh,light,model.leftLeg,FLANK,FeralWoundFace.BACK,.15f,6.2f,-2.32f,a,.27f,true,pigment);
            wound(pose,mesh,light,model.rightLeg,FLANK,FeralWoundFace.SIDE_NEGATIVE_X,-.15f,6.35f,-2.32f,a,.24f,false,pigment);
            wound(pose,mesh,light,model.leftLeg,FLANK,FeralWoundFace.SIDE_POSITIVE_X,.12f,4.75f,-2.32f,a,.28f,true,pigment);
        }
    }

    private void renderFall(PoseStack pose,MultiBufferSource buffers,int light,AbstractClientPlayer p,float age,float missing){
        var bruise=bruises.get(p);
        if(bruise==null && missing<=0)return;
        float severity=severity(missing,p.getMaxHealth());
        if(bruise==null){bruise=new Animation(missing,severity,age);bruises.put(p,bruise);}
        bruise.update(missing,severity,age);
        if(bruise.open<=.002f){bruises.remove(p);return;}
        var m=getParentModel();
        var mesh=buffers.getBuffer(DECAL);
        float outerArm=FeralWoundFace.armOutside("slim".equals(p.getModelName()));
        if(p.getItemBySlot(EquipmentSlot.LEGS).isEmpty()){
            wound(pose,mesh,light,m.leftLeg,BRUISE,.15f,6.8f,-2.32f,bruise,.02f,false,-1);
            wound(pose,mesh,light,m.rightLeg,SCRAPE,-.1f,7.8f,-2.32f,bruise,.16f,true,-1);
            wound(pose,mesh,light,m.leftLeg,BRUISE,FeralWoundFace.SIDE_POSITIVE_X,.1f,6.8f,-2.32f,bruise,.04f,true,-1);
            wound(pose,mesh,light,m.rightLeg,BRUISE,FeralWoundFace.SIDE_NEGATIVE_X,-.1f,7.5f,-2.32f,bruise,.07f,false,-1);
            wound(pose,mesh,light,m.rightLeg,BRUISE,FeralWoundFace.BACK,.06f,6.7f,-2.32f,bruise,.08f,true,-1);
        }
        if(p.getItemBySlot(EquipmentSlot.CHEST).isEmpty()){
            wound(pose,mesh,light,m.rightArm,BRUISE,-.65f,7.5f,-2.32f,bruise,.24f,true,-1);
            wound(pose,mesh,light,m.leftArm,SCRAPE,.55f,5.7f,-2.32f,bruise,.32f,false,-1);
            wound(pose,mesh,light,m.body,BRUISE,1.7f,7.1f,-2.31f,bruise,.49f,false,-1);
            wound(pose,mesh,light,m.rightArm,BRUISE,FeralWoundFace.SIDE_NEGATIVE_X,0,7.6f,-outerArm,bruise,.14f,true,-1);
            wound(pose,mesh,light,m.leftArm,BRUISE,FeralWoundFace.SIDE_POSITIVE_X,0,6.1f,-outerArm,bruise,.17f,false,-1);
            wound(pose,mesh,light,m.body,BRUISE,FeralWoundFace.BACK,-1.3f,6.9f,-2.32f,bruise,.25f,false,-1);
            wound(pose,mesh,light,m.body,BRUISE,FeralWoundFace.SIDE_POSITIVE_X,0,7.7f,-4.32f,bruise,.28f,true,-1);
        }
        if(p.getItemBySlot(EquipmentSlot.HEAD).isEmpty())
            wound(pose,mesh,light,m.head,BRUISE,-2f,-3.9f,-4.56f,bruise,.68f,false,-1);
    }

    static float severity(float missing, float max) {
        return (float) Math.sqrt(Mth.clamp(missing / Math.max(.001f, max), 0f, 1f));
    }

    static float exposedBone(float severity) {
        // Start revealing bone below one quarter health; more shows as the player approaches death.
        return Mth.clamp((severity - (float) Math.sqrt(.75f)) * 27f, 0f, 1f);
    }

    private static void wound(PoseStack pose, VertexConsumer mesh, int light, ModelPart part, String[] mask,
                              float centerX, float centerY, float z, Animation a, float threshold, boolean mirror, int pigment) {
        wound(pose,mesh,light,part,mask,FeralWoundFace.FRONT,centerX,centerY,z,a,threshold,mirror,pigment);
    }

    private static void wound(PoseStack pose, VertexConsumer mesh, int light, ModelPart part, String[] mask,
                              FeralWoundFace face,float centerX,float centerY,float z,
                              Animation a,float threshold,boolean mirror,int pigment){
        if (!part.visible || part.skipDraw || a.open <= threshold) return;
        float visible = (a.open - threshold) / (1 - threshold);
        pose.pushPose();
        part.translateAndRotate(pose);
        pose.scale(1 / 16f, 1 / 16f, 1 / 16f);
        face.orient(pose);
        PoseStack.Pose matrix = pose.last();
        for (int row = 0; row < mask.length; row++) {
            String pixels = mask[row];
            for (int col = 0; col < pixels.length(); col++) {
                char value = pixels.charAt(col);
                if (value == ' ') continue;
                boolean rib = value == 'B';
                if (rib) value = 'X';
                float dx = col - (pixels.length() - 1) * .5f;
                float dy = row - (mask.length - 1) * .5f;
                // Close from the outer edges toward the darker center.
                float need = rib ? .30f + .055f * Math.abs(dy) : value == 'o' ? .025f : value == 'X' ? .13f + .17f * Math.abs(dy)
                    : .24f + .095f * Math.abs(dx) + .095f * Math.abs(dy);
                float alpha = Mth.clamp((visible - need) * 8, 0, 1);
                if (alpha <= .008f) continue;
                float glow = a.flash * Mth.clamp(1 - Math.abs(visible - need) * 6, 0, 1);
                int color = value == 'o' ? 0x391721 : value == 'X' ? 0x822633 : 0xa34042;
                if(pigment<0)color=value=='o'?0x412c51:value=='X'?0x634365:0x80596d;
                float bone = rib && pigment>=0 ? exposedBone(a.open) : 0f;
                int red = channel(color, pigment, 16, bone, glow, 244);
                int green = channel(color, pigment, 8, bone, glow, 141);
                int blue = channel(color, pigment, 0, bone, glow, 85);
                float x = centerX + (mirror ? -dx : dx) * PIXEL;
                float y = centerY + dy * PIXEL;
                float half = PIXEL * .5f - INSET;
                int opacity = (int)(alpha * 236);
                vertex(mesh, matrix, light, x-half, y-half, z, 0, 0, red, green, blue, opacity);
                vertex(mesh, matrix, light, x-half, y+half, z, 0, 1, red, green, blue, opacity);
                vertex(mesh, matrix, light, x+half, y+half, z, 1, 1, red, green, blue, opacity);
                vertex(mesh, matrix, light, x+half, y-half, z, 1, 0, red, green, blue, opacity);
            }
        }
        pose.popPose();
    }

    private static int channel(int wound, int bone, int shift, float exposure, float glow, int heat) {
        float stain = Mth.lerp(glow * .67f, wound >> shift & 255, heat);
        return (int) Mth.lerp(exposure, stain, bone >> shift & 255);
    }

    private static void vertex(VertexConsumer mesh, PoseStack.Pose pose, int light, float x, float y, float z,
                               float u, float v, int r, int g, int b, int a) {
        mesh.vertex(pose.pose(), x, y, z).color(r, g, b, a).uv(u, v)
            .overlayCoords(OverlayTexture.NO_OVERLAY).uv2(light).normal(pose.normal(), 0, 0, -1).endVertex();
    }

    static final class Animation {
        float missing, open, lastAge, flash;

        Animation(float missing, float open, float age) {
            this.missing = missing;
            this.open = open;
            this.lastAge = age;
        }

        void update(float currentMissing, float goal, float age) {
            float step = Mth.clamp(age - lastAge, 0, 20);
            if (currentMissing + .001f < missing) flash = 1;
            else flash = Math.max(0, flash - step / 11);
            missing = currentMissing;
            lastAge = age;
            if (goal > open) open = goal;
            else open = Math.max(goal, open - step * .035f);
        }
    }
}