package dev.xgeneration.feral;

import com.mojang.blaze3d.vertex.PoseStack;
import com.mojang.blaze3d.vertex.VertexConsumer;
import com.mojang.math.Axis;
import dev.xgeneration.XGeneration;
import net.minecraft.client.Minecraft;
import net.minecraft.client.renderer.MultiBufferSource;
import net.minecraft.client.renderer.RenderType;
import net.minecraft.client.renderer.blockentity.BlockEntityRenderer;
import net.minecraft.client.renderer.blockentity.BlockEntityRendererProvider;
import net.minecraft.client.renderer.texture.TextureAtlas;
import net.minecraft.client.renderer.texture.TextureAtlasSprite;
import net.minecraft.resources.ResourceLocation;
import net.minecraftforge.api.distmarker.Dist;
import net.minecraftforge.client.event.EntityRenderersEvent;
import net.minecraftforge.eventbus.api.SubscribeEvent;
import net.minecraftforge.fml.common.Mod;

@Mod.EventBusSubscriber(modid = XGeneration.ID, value = Dist.CLIENT, bus = Mod.EventBusSubscriber.Bus.MOD)
public final class ImplantWaterRenderer implements BlockEntityRenderer<ImplantChamber.Tank> {
    private static final ResourceLocation WATER = ResourceLocation.parse("minecraft:block/water_still");
    private static final ResourceLocation WHITE = ResourceLocation.parse("minecraft:block/quartz_block_side");
    private static final ResourceLocation DARK = ResourceLocation.parse("minecraft:block/black_concrete");
    private static final ResourceLocation STEEL = ResourceLocation.parse("minecraft:block/gray_concrete");
    private static final ResourceLocation LIGHT = ResourceLocation.parse("minecraft:block/sea_lantern");
    private static final ResourceLocation GLASS = ResourceLocation.parse("minecraft:block/glass");
    private static final ResourceLocation STRIPE = XGeneration.id("block/weapon_x_caution");
    static final float FLOOR = ImplantChamber.WATER_FLOOR;
    static final float FULL = ImplantChamber.WATER_FULL;

    public ImplantWaterRenderer(BlockEntityRendererProvider.Context context) {}

    @SubscribeEvent
    public static void register(EntityRenderersEvent.RegisterRenderers event) {
        event.registerBlockEntityRenderer(ImplantChamber.TANK.get(),ImplantWaterRenderer::new);
    }

    @Override public void render(ImplantChamber.Tank tank, float partial, PoseStack poses, MultiBufferSource buffers,
                                 int light, int overlay) {
        var font=Minecraft.getInstance().font;
        String digits=tank.secondsLeft()>0 ? tank.secondsLeft()+"s" : "--";
        var facing=tank.getBlockState().getValue(ImplantChamber.ChamberBlock.FACING);
        poses.pushPose();
        poses.translate(.5,2.78,.5);
        poses.mulPose(Axis.YP.rotationDegrees(-facing.toYRot()));
        poses.translate(0,0,.545);
        poses.scale(.021f,-.021f,.021f);
        font.drawInBatch(digits,-font.width(digits)/2f,-4,0xff67f9ff,false,poses.last().pose(),buffers,
            net.minecraft.client.gui.Font.DisplayMode.NORMAL,0,0xf000f0);
        poses.popPose();

        renderDoors(tank, partial, facing, poses, buffers, light, overlay, false);

        float fill=tank.visualWater(partial);
        if(fill>.001f){
            var sprite=Minecraft.getInstance().getTextureAtlas(TextureAtlas.LOCATION_BLOCKS).apply(WATER);
            var out=buffers.getBuffer(ChamberRenderTypes.TRANSLUCENT_NO_DEPTH);
            var pose=poses.last();
            float x=.102f,X=.898f,z=.102f,Z=.898f,y=FLOOR,Y=y+(FULL-y)*fill;
            // Underwater fog and the vanilla overlay already cover the submerged camera.
            var eye=Minecraft.getInstance().gameRenderer.getMainCamera().getPosition();
            var base=tank.getBlockPos();
            if (!(eye.x>base.getX()+x && eye.x<base.getX()+X && eye.z>base.getZ()+z && eye.z<base.getZ()+Z
                    && eye.y>base.getY()+y && eye.y<base.getY()+Y)) {
                int custom=tank.fluidColor();
                if (custom!=0) {
                    int cr=(custom>>16)&255, cg=(custom>>8)&255, cb=custom&255;
                    quad(out,pose,sprite,new float[]{x,y,z, X,y,z, X,Y,z, x,Y,z},0,0,-1,cr,cg,cb,105,light,overlay);
                    quad(out,pose,sprite,new float[]{X,y,Z, x,y,Z, x,Y,Z, X,Y,Z},0,0,1,(cr*4)/5,(cg*4)/5,(cb*4)/5,90,light,overlay);
                    quad(out,pose,sprite,new float[]{x,y,Z, x,y,z, x,Y,z, x,Y,Z},-1,0,0,(cr*7)/8,(cg*7)/8,(cb*7)/8,95,light,overlay);
                    quad(out,pose,sprite,new float[]{X,y,z, X,y,Z, X,Y,Z, X,Y,z},1,0,0,(cr*7)/8,(cg*7)/8,(cb*7)/8,95,light,overlay);
                    quad(out,pose,sprite,new float[]{x,Y,z, X,Y,z, X,Y,Z, x,Y,Z},0,1,0,Math.min(255,cr+45),Math.min(255,cg+45),Math.min(255,cb+45),135,light,overlay);
                } else {
                    quad(out,pose,sprite,new float[]{x,y,z, X,y,z, X,Y,z, x,Y,z},0,0,-1,55,165,230,72,light,overlay);
                    quad(out,pose,sprite,new float[]{X,y,Z, x,y,Z, x,Y,Z, X,Y,Z},0,0,1,45,140,205,62,light,overlay);
                    quad(out,pose,sprite,new float[]{x,y,Z, x,y,z, x,Y,z, x,Y,Z},-1,0,0,48,150,212,65,light,overlay);
                    quad(out,pose,sprite,new float[]{X,y,z, X,y,Z, X,Y,Z, X,Y,z},1,0,0,48,150,212,65,light,overlay);
                    quad(out,pose,sprite,new float[]{x,Y,z, X,Y,z, X,Y,Z, x,Y,Z},0,1,0,110,210,245,105,light,overlay);
                }
            }
        }
        // 半透明观察窗玻璃在液体之后绘制，保持高透光率，从舱外能清晰看见舱内受试者
        renderDoors(tank, partial, facing, poses, buffers, light, overlay, true);
    }

    /** 双开装甲玻璃门平滑开合动画（铰链位于门框两侧，向外平缓旋开 105°）。 */
    private static void renderDoors(ImplantChamber.Tank tank, float partial, net.minecraft.core.Direction facing,
                                    PoseStack poses, MultiBufferSource buffers, int light, int overlay, boolean glassPass) {
        float open = tank.doorOpenFraction(partial);
        float angle = open * 105.0F;
        var atlas = Minecraft.getInstance().getTextureAtlas(TextureAtlas.LOCATION_BLOCKS);
        var white = atlas.apply(WHITE);
        var dark = atlas.apply(DARK);
        var steel = atlas.apply(STEEL);
        var glow = atlas.apply(LIGHT);
        var stripe = atlas.apply(STRIPE);
        var glass = atlas.apply(GLASS);
        var solid = glassPass ? null : buffers.getBuffer(RenderType.entitySolid(TextureAtlas.LOCATION_BLOCKS));
        var trans = glassPass ? buffers.getBuffer(ChamberRenderTypes.TRANSLUCENT_NO_DEPTH) : null;

        poses.pushPose();
        poses.translate(0.5F, 0.0F, 0.5F);
        poses.mulPose(Axis.YP.rotationDegrees(180.0F - facing.toYRot()));
        poses.translate(-0.5F, 0.0F, -0.5F);

        // 左门页（铰链在 x = 1.5/16, z = 0.95/16）
        poses.pushPose();
        poses.translate(1.5F / 16.0F, 0.0F, 0.95F / 16.0F);
        poses.mulPose(Axis.YP.rotationDegrees(angle));
        poses.translate(-1.5F / 16.0F, 0.0F, -0.95F / 16.0F);
        renderDoorLeaf(poses.last(), solid, trans, true, glassPass, white, dark, steel, glow, stripe, glass, light, overlay);
        poses.popPose();

        // 右门页（铰链在 x = 14.5/16, z = 0.95/16）
        poses.pushPose();
        poses.translate(14.5F / 16.0F, 0.0F, 0.95F / 16.0F);
        poses.mulPose(Axis.YP.rotationDegrees(-angle));
        poses.translate(-14.5F / 16.0F, 0.0F, -0.95F / 16.0F);
        renderDoorLeaf(poses.last(), solid, trans, false, glassPass, white, dark, steel, glow, stripe, glass, light, overlay);
        poses.popPose();

        poses.popPose();
    }

    private static void renderDoorLeaf(PoseStack.Pose pose, VertexConsumer solid, VertexConsumer trans, boolean left, boolean glassPass,
                                       TextureAtlasSprite white, TextureAtlasSprite dark, TextureAtlasSprite steel,
                                       TextureAtlasSprite glow, TextureAtlasSprite stripe, TextureAtlasSprite glass,
                                       int light, int overlay) {
        if (glassPass) {
            // 高透光单层观察窗玻璃，避免双面叠加遮挡舱内受试者
            float x0 = (left ? 1.5F : 8.13F) / 16.0F;
            float x1 = (left ? 7.87F : 14.5F) / 16.0F;
            float y0 = 7.25F / 16.0F, y1 = 38.86F / 16.0F;
            float z = 1.05F / 16.0F;
            quad(trans, pose, glass, new float[]{x1,y0,z, x0,y0,z, x0,y1,z, x1,y1,z}, 0,0,-1, 195,235,255,62, light, overlay);
            return;
        }
        float x0 = left ? 1.5F : 8.0F;
        float x1 = left ? 8.0F : 14.5F;
        // 下部白色装甲与深色边条
        box(solid, pose, white, x0, 3.0F, 0.29F, x1, 6.6F, 1.45F, 255, 255, 255, 255, light, overlay);
        box(solid, pose, dark, x0, 6.6F, 0.58F, x1, 7.25F, 1.45F, 255, 255, 255, 255, light, overlay);
        // 警示条纹
        float sx0 = left ? 2.0F : 10.9F;
        float sx1 = left ? 5.1F : 14.0F;
        box(solid, pose, stripe, sx0, 4.2F, 0.04F, sx1, 5.42F, 0.29F, 255, 255, 255, 255, light, overlay);
        // 上部白色门楣与深色边条（总高 32+10 = 42 px）
        box(solid, pose, white, x0, 39.5F, 0.35F, x1, 42.0F, 1.40F, 255, 255, 255, 255, light, overlay);
        box(solid, pose, dark, x0, 38.86F, 0.55F, x1, 39.5F, 1.30F, 255, 255, 255, 255, light, overlay);
        // 中缝钢条
        float seal0 = left ? 7.87F : 8.0F;
        float seal1 = left ? 8.0F : 8.13F;
        box(solid, pose, steel, seal0, 7.25F, 0.72F, seal1, 38.86F, 1.27F, 255, 255, 255, 255, light, overlay);
        // 中央门锁与发光指示条（位于中段 y = 16 + 1.5..9 = 17.5..25）
        float lx0 = left ? 6.68F : 8.13F;
        float lx1 = left ? 7.87F : 9.32F;
        box(solid, pose, steel, lx0, 17.5F, 0.18F, lx1, 25.0F, 0.95F, 255, 255, 255, 255, light, overlay);
        float dx0 = left ? 6.97F : 8.42F;
        float dx1 = left ? 7.58F : 9.03F;
        box(solid, pose, dark, dx0, 18.23F, -0.10F, dx1, 24.27F, 0.18F, 255, 255, 255, 255, light, overlay);
        float gx0 = left ? 6.99F : 8.45F;
        float gx1 = left ? 7.55F : 9.01F;
        box(solid, pose, glow, gx0, 20.60F, -0.22F, gx1, 21.90F, -0.10F, 255, 255, 255, 255, 0xf000f0, overlay);
    }

    /** 按像素坐标（1/16 方块）绘制六面长方体。 */
    private static void box(VertexConsumer out, PoseStack.Pose pose, TextureAtlasSprite s,
                            float px0, float py0, float pz0, float px1, float py1, float pz1,
                            int r, int g, int b, int a, int light, int overlay) {
        float x0 = px0 / 16.0F, y0 = py0 / 16.0F, z0 = pz0 / 16.0F;
        float x1 = px1 / 16.0F, y1 = py1 / 16.0F, z1 = pz1 / 16.0F;
        // North (-Z)
        quad(out, pose, s, new float[]{x1,y0,z0, x0,y0,z0, x0,y1,z0, x1,y1,z0}, 0,0,-1, r,g,b,a, light, overlay);
        // South (+Z)
        quad(out, pose, s, new float[]{x0,y0,z1, x1,y0,z1, x1,y1,z1, x0,y1,z1}, 0,0,1, (r*9)/10,(g*9)/10,(b*9)/10,a, light, overlay);
        // West (-X)
        quad(out, pose, s, new float[]{x0,y0,z0, x0,y0,z1, x0,y1,z1, x0,y1,z0}, -1,0,0, (r*8)/10,(g*8)/10,(b*8)/10,a, light, overlay);
        // East (+X)
        quad(out, pose, s, new float[]{x1,y0,z1, x1,y0,z0, x1,y1,z0, x1,y1,z1}, 1,0,0, (r*8)/10,(g*8)/10,(b*8)/10,a, light, overlay);
        // Up (+Y)
        quad(out, pose, s, new float[]{x0,y1,z1, x1,y1,z1, x1,y1,z0, x0,y1,z0}, 0,1,0, r,g,b,a, light, overlay);
        // Down (-Y)
        quad(out, pose, s, new float[]{x0,y0,z0, x1,y0,z0, x1,y0,z1, x0,y0,z1}, 0,-1,0, (r*7)/10,(g*7)/10,(b*7)/10,a, light, overlay);
    }

    private static void quad(VertexConsumer out, PoseStack.Pose p, TextureAtlasSprite s,float[] xyz,
                             int nx,int ny,int nz,int r,int g,int b,int a,int light,int overlay) {
        for(int i=0;i<4;i++){
            float u=i==0||i==3?s.getU0():s.getU1(),v=i<2?s.getV1():s.getV0();
            int j=i*3;
            out.vertex(p.pose(),xyz[j],xyz[j+1],xyz[j+2]).color(r,g,b,a).uv(u,v)
                .overlayCoords(overlay).uv2(light).normal(p.normal(),nx,ny,nz).endVertex();
        }
    }

    /** 客户端同步锁死实验舱内受试者的 WASD/跳跃/潜行输入，避免与服务端居中固定拉扯抖动。 */
    @Mod.EventBusSubscriber(modid = XGeneration.ID, value = Dist.CLIENT)
    public static final class InputLock {
        @SubscribeEvent
        public static void onMovementInput(net.minecraftforge.client.event.MovementInputUpdateEvent event) {
            if (ImplantChamber.activeChamberBase(event.getEntity()) == null) return;
            var in = event.getInput();
            in.forwardImpulse = 0.0F;
            in.leftImpulse = 0.0F;
            in.up = false;
            in.down = false;
            in.left = false;
            in.right = false;
            in.jumping = false;
            in.shiftKeyDown = false;
        }

        /** 实验舱手术期间：低血量时在屏幕边缘叠加脉动血红危险提示。 */
        @SubscribeEvent
        public static void onRenderVitals(net.minecraftforge.client.event.RenderGuiOverlayEvent.Post event) {
            if (event.getOverlay() != net.minecraftforge.client.gui.overlay.VanillaGuiOverlay.VIGNETTE.type()) return;
            var mc = Minecraft.getInstance();
            var p = mc.player;
            if (p == null || !p.isAlive() || mc.options.hideGui) return;
            if (ImplantChamber.activeChamberBase(p) == null) return;
            float hpFrac = net.minecraft.util.Mth.clamp(p.getHealth() / Math.max(1.0F, p.getMaxHealth()), 0.0F, 1.0F);
            float hurt = 1.0F - hpFrac;
            if (hurt <= 0.03F) return;
            var g = event.getGuiGraphics();
            int w = event.getWindow().getGuiScaledWidth();
            int h = event.getWindow().getGuiScaledHeight();
            double t = p.tickCount + event.getPartialTick();
            float speed = hpFrac < 0.35F ? 0.34F : 0.18F;
            float pulse = 0.72F + 0.28F * (float) Math.sin(t * speed);
            int alpha = net.minecraft.util.Mth.clamp(Math.round(165.0F * hurt * pulse), 0, 175);
            if (alpha <= 4) return;
            int col = (alpha << 24) | 0x9E0A14;
            int bandH = Math.max(14, Math.round(h * (0.12F + 0.14F * hurt)));
            int bandW = Math.max(14, Math.round(w * (0.09F + 0.10F * hurt)));
            g.fillGradient(0, 0, w, bandH, col, 0x009E0A14);
            g.fillGradient(0, h - bandH, w, h, 0x009E0A14, col);
            int strips = 6;
            int step = Math.max(2, bandW / strips);
            for (int i = 0; i < strips; i++) {
                float f = 1.0F - (i / (float) strips);
                int a = Math.round(alpha * 0.70F * f * f);
                if (a <= 2) continue;
                int sc = (a << 24) | 0x9E0A14;
                g.fill(i * step, 0, (i + 1) * step, h, sc);
                g.fill(w - (i + 1) * step, 0, w - i * step, h, sc);
            }
        }
    }

    /** 关闭深度写入的半透明管线：兼容 Oculus/光影，确保舱内液体与玻璃门绝不会遮挡舱内玩家。 */
    private static final class ChamberRenderTypes extends RenderType {
        private ChamberRenderTypes() {
            super("", com.mojang.blaze3d.vertex.DefaultVertexFormat.NEW_ENTITY,
                com.mojang.blaze3d.vertex.VertexFormat.Mode.QUADS, 256, false, true, () -> {}, () -> {});
        }
        static final RenderType TRANSLUCENT_NO_DEPTH = create(
            "xgeneration_chamber_translucent",
            com.mojang.blaze3d.vertex.DefaultVertexFormat.NEW_ENTITY,
            com.mojang.blaze3d.vertex.VertexFormat.Mode.QUADS,
            256, true, true,
            CompositeState.builder()
                .setShaderState(RENDERTYPE_ENTITY_TRANSLUCENT_SHADER)
                .setTextureState(new TextureStateShard(TextureAtlas.LOCATION_BLOCKS, false, false))
                .setTransparencyState(TRANSLUCENT_TRANSPARENCY)
                .setCullState(NO_CULL)
                .setLightmapState(LIGHTMAP)
                .setOverlayState(OVERLAY)
                .setWriteMaskState(COLOR_WRITE)
                .createCompositeState(false)
        );
    }
}
