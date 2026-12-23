package dev.xgeneration.mistersinister;

import dev.xgeneration.XGeneration;
import net.minecraft.resources.ResourceLocation;
import net.minecraftforge.eventbus.api.IEventBus;

/**
 * 凶兆先生（Mister Sinister）角色框架入口。当前只有注册占位，技能与玩法后续在此模块接入。
 */
public final class MisterSinister {
    public static final ResourceLocation ID = XGeneration.id("mister_sinister");

    private MisterSinister() {}

    public static void init(IEventBus modBus) {
    }
}