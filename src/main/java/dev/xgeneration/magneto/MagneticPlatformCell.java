package dev.xgeneration.magneto;

import dev.xgeneration.XGeneration;
import net.minecraft.core.BlockPos;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.network.protocol.Packet;
import net.minecraft.network.protocol.game.ClientGamePacketListener;
import net.minecraft.network.syncher.*;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.entity.*;
import net.minecraft.world.level.Level;
import net.minecraft.world.phys.Vec3;
import net.minecraftforge.eventbus.api.SubscribeEvent;
import net.minecraftforge.fml.common.Mod;
import net.minecraftforge.network.NetworkHooks;
import net.minecraftforge.registries.*;

/** Collision and picking only. The escrow, not this transient entity, owns the block. */
@Mod.EventBusSubscriber(modid=XGeneration.ID,bus=Mod.EventBusSubscriber.Bus.MOD)
public final class MagneticPlatformCell extends Entity {
    public static final RegistryObject<EntityType<MagneticPlatformCell>> TYPE=
        RegistryObject.create(XGeneration.id("magnetic_platform_cell"),ForgeRegistries.ENTITY_TYPES);
    private static final EntityDataAccessor<Integer> OWNER=SynchedEntityData.defineId(MagneticPlatformCell.class,EntityDataSerializers.INT);
    private static final EntityDataAccessor<BlockPos> SOURCE=SynchedEntityData.defineId(MagneticPlatformCell.class,EntityDataSerializers.BLOCK_POS);
    private static final EntityDataAccessor<Integer> STAGE=SynchedEntityData.defineId(MagneticPlatformCell.class,EntityDataSerializers.INT);
    @SubscribeEvent public static void register(RegisterEvent e){
        e.register(ForgeRegistries.Keys.ENTITY_TYPES,TYPE.getId(),()->EntityType.Builder
            .<MagneticPlatformCell>of(MagneticPlatformCell::new,MobCategory.MISC).sized(1,1)
            .noSave().noSummon().fireImmune().clientTrackingRange(5).updateInterval(1).build(TYPE.getId().toString()));
    }
    private MagneticPlatformCell(EntityType<?> type,Level level){super(type,level);setInvulnerable(true);}
    MagneticPlatformCell(ServerPlayer player,BlockPos source,Vec3 center){
        this(TYPE.get(),player.level());
        entityData.set(OWNER,player.getId());entityData.set(SOURCE,source);
        setPos(center.x,center.y-.5,center.z);
    }
    @Override protected void defineSynchedData(){
        entityData.define(OWNER,-1);entityData.define(SOURCE,BlockPos.ZERO);entityData.define(STAGE,-1);
    }
    public int owner(){return entityData.get(OWNER);}
    public BlockPos source(){return entityData.get(SOURCE);}
    public int stage(){return entityData.get(STAGE);}
    void stage(int stage){entityData.set(STAGE,stage);}
    @Override public boolean canBeCollidedWith(){return !isRemoved();}
    @Override public boolean isPickable(){return !isRemoved();}
    @Override public boolean skipAttackInteraction(Entity attacker){return true;}
    @Override public void tick(){}
    @Override protected void readAdditionalSaveData(CompoundTag tag){}
    @Override protected void addAdditionalSaveData(CompoundTag tag){}
    @Override public Packet<ClientGamePacketListener> getAddEntityPacket(){return NetworkHooks.getEntitySpawningPacket(this);}
}
