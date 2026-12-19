package dev.xgeneration.iceman;

import java.util.Map;
import java.util.UUID;
import java.util.WeakHashMap;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.sounds.SoundEvents;
import net.minecraft.sounds.SoundSource;
import net.minecraft.tags.DamageTypeTags;
import net.minecraft.util.Mth;
import net.minecraft.world.damagesource.DamageSource;
import net.minecraft.world.entity.LivingEntity;
import net.minecraft.world.entity.ai.attributes.AttributeModifier;
import net.minecraft.world.entity.ai.attributes.Attributes;
import net.minecraft.world.phys.Vec3;
import net.minecraftforge.event.entity.living.LivingDamageEvent;

final class IceBodyGuard {
    // Preserve the original stored 0..18 integrity units across old saves and levels.
    // The real shield capacity for a hit is the selected tier times that saved fraction.
    static final float FULL=18f;
    private static final Tier NOVICE=new Tier(0,0,0,0);
    private static final Tier TRAINED=new Tier(11,.25f,.15,0);
    private static final Tier MASTER=new Tier(18,.45f,.35,4);
    private record Tier(int capacity,float reduction,double stagger,double vitality) {}
    static final String INTEGRITY="body_integrity", REBUILDING="body_rebuilding", NEXT_PATCH="body_next_patch";
    private static final UUID ANCHOR=UUID.fromString("ecf17b6d-86fe-4af6-9266-a780e950ef2e");
    private static final UUID VITALITY=UUID.fromString("736a4143-8fb7-4587-a457-24fc9b2f25f1");
    private static final Map<ServerPlayer,Seen> BODY_SENT=new WeakHashMap<>();
    private record Seen(int stage,long sentAt) {}
    private IceBodyGuard() {}

    private static long now(ServerPlayer p) { return p.server.overworld().getGameTime(); }

    private static Tier tier(int level) {
        return level>=3 ? MASTER : level>=2 ? TRAINED : NOVICE;
    }

    static int durabilityCapacity(int level) { return tier(level).capacity(); }

    static int missingDurabilityTenths(ServerPlayer p,int level) {
        var tier=tier(level);
        return Math.round((tier.capacity()-remaining(Iceman.guardRead(p),tier))*10);
    }

    private static float remaining(CompoundTag data,Tier tier) {
        return tier.capacity()*(integrity(data)/FULL);
    }

    private static float integrity(CompoundTag data) {
        if(!data.contains(INTEGRITY)) return FULL;
        float stored=data.getFloat(INTEGRITY);
        return Float.isFinite(stored)?Mth.clamp(stored,0,FULL):FULL;
    }

    static boolean complete(ServerPlayer p) {return !Iceman.guardRead(p).getBoolean(REBUILDING);}

    static boolean canCushion(ServerPlayer p) {
        return p.isAlive() && !p.isSpectator() && Iceman.powered(p) &&
            !complete(p);
    }

    private static float stability(CompoundTag data) {
        return data.getBoolean(REBUILDING)?Mth.lerp(integrity(data)/FULL,.25f,1):1;
    }

    static void setAnchored(ServerPlayer p,boolean active) {
        Tier tier=active ? tier(Iceman.level(p)) : NOVICE;
        var data=Iceman.guardRead(p);
        updateVitality(p,active && !data.getBoolean(REBUILDING) ? tier.vitality() : 0);
        var attr=p.getAttribute(Attributes.KNOCKBACK_RESISTANCE);
        if(attr==null)return;
        var previous=attr.getModifier(ANCHOR);
        var target=tier.stagger()*stability(data);
        if(target<=0){
            if(previous!=null)attr.removeModifier(ANCHOR);
            return;
        }
        if(previous!=null && Math.abs(previous.getAmount()-target)<1e-5)return;
        if(previous!=null)attr.removeModifier(ANCHOR);
        attr.addTransientModifier(new AttributeModifier(ANCHOR,"Iceman frozen body stability",target,
            AttributeModifier.Operation.ADDITION));
    }

    private static void updateVitality(ServerPlayer p,double amount) {
        var attr=p.getAttribute(Attributes.MAX_HEALTH);
        if(attr==null)return;
        var previous=attr.getModifier(VITALITY);
        if(previous!=null && previous.getAmount()==amount)return;
        if(previous!=null)attr.removeModifier(VITALITY);
        if(amount>0) {
            // Only add room for normal healing. Never fill newly gained hearts on toggling or rebuilding.
            attr.addTransientModifier(new AttributeModifier(VITALITY,"Iceman complete ice body vitality",amount,
                AttributeModifier.Operation.ADDITION));
        }
        if(previous!=null && p.getHealth()>p.getMaxHealth())p.setHealth(p.getMaxHealth());
    }

    private static int stage(CompoundTag data) {
        return data.getBoolean(REBUILDING)?
            Mth.clamp(4+(int)(8*integrity(data)/FULL),4,11):12;
    }

    static int visualStage(ServerPlayer p) {return stage(Iceman.guardRead(p));}

    static void formStarted(ServerPlayer p) {
        setAnchored(p,true);
        broadcast(p,true);
    }

    private static void broadcast(ServerPlayer p,boolean force) {
        int progress=stage(Iceman.guardRead(p));
        long now=now(p);
        var before=BODY_SENT.get(p);
        if(!force && before!=null && progress==before.stage &&
                (progress==12 || now-before.sentAt<42)) return;
        BODY_SENT.put(p,new Seen(progress,now));
        IceStatus.bodyIntegrity(p,progress);
    }

    /** Rebuild while human or transformed. Damage during a partial form briefly delays regrowth. */
    static void tick(ServerPlayer p,boolean active) {
        var read=Iceman.guardRead(p);
        boolean rebuilding=read.getBoolean(REBUILDING);
        if(!active && !rebuilding) return;
        float left=integrity(read);
        long now=now(p), next=read.getLong(NEXT_PATCH);
        if((active||rebuilding) && left<FULL && now>=next){
            var data=Iceman.guardData(p);
            // Recover across time away/dimension travel, rather than resetting on toggle.
            long steps=rebuilding?Math.min(12,1+Math.max(0,now-next)/20):1;
            float restored=Math.min(FULL,left+steps*(rebuilding?1.5f:1));
            data.putFloat(INTEGRITY,restored);
            data.putLong(NEXT_PATCH,now+20);
            if(restored>=FULL) data.remove(REBUILDING);
        }
        if(active){
            setAnchored(p,true);
            broadcast(p,false);
        }
    }

    private static boolean combat(DamageSource source) {
        if(source.is(DamageTypeTags.BYPASSES_INVULNERABILITY)) return false;
        return source.getEntity() instanceof LivingEntity || source.is(DamageTypeTags.IS_PROJECTILE) ||
               source.is(DamageTypeTags.IS_EXPLOSION);
    }

    /** Applied to health damage after armor/absorption. Only actual blocked damage wears the ice. */
    static void defend(LivingDamageEvent e) {
        if(!(e.getEntity() instanceof ServerPlayer p) || !p.isAlive() || !Iceman.iceForm(p) ||
                !Iceman.powered(p) || !combat(e.getSource())) return;
        var tier=tier(Iceman.level(p));
        float incoming=e.getAmount();
        if(tier.capacity()<=0 || !Float.isFinite(incoming) || incoming<=0)return;
        var data=Iceman.guardData(p);
        boolean rebuilding=data.getBoolean(REBUILDING);
        long now=now(p);
        float left=remaining(data,tier);
        float blocked=Math.min(left,incoming*tier.reduction()*stability(data));
        e.setAmount(incoming-blocked);
        float remainder=left-blocked;
        data.putFloat(INTEGRITY,FULL*(remainder/tier.capacity()));
        if(rebuilding) {
            data.putLong(NEXT_PATCH,now+30);
            setAnchored(p,true);
            broadcast(p,false);
        } else {
            data.putLong(NEXT_PATCH,now+100);
            if(remainder<=.0001f) {
                data.putBoolean(REBUILDING,true);
                data.putLong(NEXT_PATCH,now+20);
                Vec3 direction=direction(e.getSource(),p);
                Iceman.breakIceBody(p);
                Vec3 at=p.position().add(0,p.getBbHeight()*.53,0);
                p.level().playSound(null,p.blockPosition(),SoundEvents.GLASS_BREAK,SoundSource.PLAYERS,1.05f,.79f);
                p.level().playSound(null,p.blockPosition(),SoundEvents.AMETHYST_BLOCK_BREAK,SoundSource.PLAYERS,.60f,1.08f);
                IceStatus.sendFX(p.serverLevel(),16,at,at.add(direction),true,p.getId(),
                    Mth.clamp(p.getBbWidth()*1.48f,.7f,1.0f));
            }
        }
    }

    private static Vec3 direction(DamageSource source,ServerPlayer p) {
        Vec3 origin=source.getSourcePosition();
        Vec3 delta=origin==null?Vec3.ZERO:p.position().subtract(origin).multiply(1,0,1).normalize();
        return delta.lengthSqr()<.001?Vec3.directionFromRotation(0,p.getYRot()+180):delta;
    }
}