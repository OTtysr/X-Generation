package dev.xgeneration.magneto;

import dev.xgeneration.XGeneration;
import net.minecraft.core.registries.Registries;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.sounds.SoundEvent;
import net.minecraft.sounds.SoundEvents;
import net.minecraft.sounds.SoundSource;
import net.minecraft.tags.BlockTags;
import net.minecraft.util.Mth;
import net.minecraft.world.level.block.SoundType;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.phys.Vec3;
import net.minecraftforge.eventbus.api.IEventBus;
import net.minecraftforge.registries.DeferredRegister;
import net.minecraftforge.registries.RegistryObject;

/** Short, positional one-shots. No sound is driven by trail frames or by client hit prediction. */
public final class MagnetoImpactAudio {
    private static final DeferredRegister<SoundEvent> SOUNDS = DeferredRegister.create(Registries.SOUND_EVENT, XGeneration.ID);
    private static final RegistryObject<SoundEvent> LAUNCH = sound("orb_launch");
    private static final RegistryObject<SoundEvent> THUD = sound("orb_thud");
    private static final RegistryObject<SoundEvent> KNOCK = sound("orb_knock");
    private static final RegistryObject<SoundEvent> CRACK = sound("orb_crack");
    private static final RegistryObject<SoundEvent> RING = sound("orb_ring");

    private MagnetoImpactAudio() {}
    private static RegistryObject<SoundEvent> sound(String name) {
        String path = "magneto." + name;
        return SOUNDS.register(path, () -> SoundEvent.createFixedRangeEvent(XGeneration.id(path), 44f));
    }
    static void register(IEventBus bus) { SOUNDS.register(bus); }

    public enum Material { SOFT, WOOD, STONE, METAL, GLASS }

    /** Classify the contextual sound family, not a table of vanilla block IDs. */
    public static Material classify(BlockState state, SoundType sound) {
        String name = sound.getHitSound().getLocation().getPath();
        if (has(name, "glass", "crystal", "amethyst", "ice")) return Material.GLASS;
        if (has(name, "metal", "iron", "chain", "anvil", "copper", "netherite", "steel", "bronze", "brass"))
            return Material.METAL;
        if (state.is(BlockTags.LOGS) || state.is(BlockTags.PLANKS)
                || has(name,"wood","stem","bamboo","ladder","scaffolding")) return Material.WOOD;
        if (has(name,"grass","gravel","sand","mud","dirt","snow","root","moss","wool","cloth","leaves","wart","slime","honey","soil"))
            return Material.SOFT;
        return Material.STONE;
    }
    private static boolean has(String name, String... terms) {
        for (String term : terms) if (name.contains(term)) return true;
        return false;
    }

    static void launch(ServerLevel level, Vec3 at, float fill) {
        float force = Mth.clamp(fill,0f,1f);
        play(level,at,LAUNCH.get(), .51f+.31f*force, 1.16f-.26f*force);
    }
    static void impact(ServerLevel level, Vec3 at, float fill, boolean paidHit, MagnetoImpactSurface surface) {
        float force = Mth.clamp(fill,0f,1f);
        if (!surface.block()) {
            // Blocked or invulnerable entities must not sound like a confirmed damaging hit.
            if (paidHit) play(level,at,THUD.get(), .61f+.30f*force, 1.06f-.28f*force);
            else play(level,at,SoundEvents.ARMOR_EQUIP_CHAIN, .17f+.07f*force, 1.38f);
            return;
        }
        float hard = surface.firmness();
        BlockState state = surface.state();
        SoundType type = state.getSoundType(level,surface.pos(),null);
        Material material = classify(state,type);
        // Keep a mod's own tactile surface sound in front; never pretend the block broke.
        float nativeGain = Mth.clamp(type.getVolume(),.30f,1.15f) * (.41f+.16f*force+.11f*hard);
        play(level,at,type.getHitSound(),nativeGain,type.getPitch()*(.94f+.18f*hard-.12f*force));
        SoundEvent accent = switch (material) {
            case SOFT -> THUD.get();
            case WOOD -> KNOCK.get();
            case STONE -> CRACK.get();
            case METAL, GLASS -> RING.get();
        };
        float brightness = switch(material) {
            case SOFT -> .86f;
            case WOOD -> .98f;
            case GLASS -> 1.47f;
            case METAL -> 1.12f;
            case STONE -> 1f;
        };
        float weight = (material == Material.GLASS ? .75f : 1f) * (.34f+.22f*hard+.28f*force);
        play(level,at,accent,weight,brightness*(.97f+.19f*hard-.22f*force));
    }
    private static void play(ServerLevel level, Vec3 at, SoundEvent event, float volume, float pitch) {
        float drift = 1f+(level.random.nextFloat()-.5f)*.065f;
        level.playSound(null,at.x,at.y,at.z,event,SoundSource.PLAYERS,volume,Mth.clamp(pitch*drift,.52f,1.8f));
    }
}
