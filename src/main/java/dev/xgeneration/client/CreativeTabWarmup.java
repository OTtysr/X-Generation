package dev.xgeneration.client;

import dev.xgeneration.XGeneration;
import dev.xgeneration.captain.Captain;
import dev.xgeneration.genetics.Genetics;
import dev.xgeneration.hulk.CrimsonRuby;
import dev.xgeneration.weapon.DeadpoolKatana;
import dev.xgeneration.weapon.DesertEagle;
import dev.xgeneration.weapon.Gatling;
import dev.xgeneration.weapon.Grenade;
import dev.xgeneration.weapon.Shotgun;
import net.minecraft.client.Minecraft;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.world.item.Item;
import net.minecraftforge.api.distmarker.Dist;
import net.minecraftforge.client.extensions.common.IClientItemExtensions;
import net.minecraftforge.eventbus.api.SubscribeEvent;
import net.minecraftforge.fml.common.Mod;
import net.minecraftforge.fml.event.lifecycle.FMLLoadCompleteEvent;

/**
 * 客户端加载完成阶段预热「X世代」创造物品栏首页的 7 个自定义 3D 物品渲染器与贴图，
 * 避免进游戏后首次点开创造页签时在同一渲染帧内同步初始化模型和上传显存导致卡顿。
 */
@Mod.EventBusSubscriber(modid = XGeneration.ID, bus = Mod.EventBusSubscriber.Bus.MOD, value = Dist.CLIENT)
public final class CreativeTabWarmup {
    private static final ResourceLocation[] PREWARM_TEXTURES = {
        XGeneration.id("textures/item/deadpool_katana.png"),
        XGeneration.id("textures/item/chrome_desert_eagle.png"),
        XGeneration.id("textures/item/chrome_shotgun.png"),
        XGeneration.id("textures/item/chrome_gatling.png"),
        XGeneration.id("textures/item/chrome_grenade.png"),
        XGeneration.id("textures/item/crimson_ruby_four_cube.png"),
        XGeneration.id("textures/entity/deadpool/voxel_white.png")
    };

    private CreativeTabWarmup() {}

    @SubscribeEvent
    public static void onLoadComplete(FMLLoadCompleteEvent event) {
        event.enqueueWork(() -> {
            Minecraft mc = Minecraft.getInstance();
            if (mc == null) return;
            Item[] customItems = {
                Captain.SHIELD.get(),
                CrimsonRuby.ITEM.get(),
                DesertEagle.ITEM.get(),
                Shotgun.ITEM.get(),
                Gatling.ITEM.get(),
                Grenade.ITEM.get(),
                DeadpoolKatana.ITEM.get()
            };
            for (Item item : customItems) {
                IClientItemExtensions.of(item).getCustomRenderer();
            }
            var textures = mc.getTextureManager();
            for (ResourceLocation tex : PREWARM_TEXTURES) {
                textures.getTexture(tex);
            }
            Genetics.creativeGeneSamples();
        });
    }
}
