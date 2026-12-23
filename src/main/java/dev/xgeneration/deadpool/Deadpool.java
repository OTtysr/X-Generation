package dev.xgeneration.deadpool;

import dev.xgeneration.XGeneration;
import net.minecraft.resources.ResourceLocation;
import net.minecraftforge.eventbus.api.IEventBus;

/**
 * 死侍（Deadpool）角色框架入口。当前只有注册占位，技能与玩法后续在此模块接入。
 */
public final class Deadpool {
    public static final ResourceLocation ID = XGeneration.id("deadpool");

    private Deadpool() {}

    public static void init(IEventBus modBus) {
    }
}