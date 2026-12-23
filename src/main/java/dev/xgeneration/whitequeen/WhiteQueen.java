package dev.xgeneration.whitequeen;

import dev.xgeneration.XGeneration;
import net.minecraft.resources.ResourceLocation;
import net.minecraftforge.eventbus.api.IEventBus;

/**
 * 白皇后（White Queen）角色框架入口。当前只有注册占位，技能与玩法后续在此模块接入。
 */
public final class WhiteQueen {
    public static final ResourceLocation ID = XGeneration.id("white_queen");

    private WhiteQueen() {}

    public static void init(IEventBus modBus) {
    }
}