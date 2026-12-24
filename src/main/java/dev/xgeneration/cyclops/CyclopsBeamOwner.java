package dev.xgeneration.cyclops;

import java.lang.ref.WeakReference;
import net.minecraft.client.Minecraft;
import net.minecraft.client.multiplayer.ClientLevel;
import net.minecraft.world.entity.LivingEntity;

/** A beam receipt is bound to the actual currently tracked client actor. Never
 * reattach an old beam to an unrelated entity merely because its numeric ID was reused. */
final class CyclopsBeamOwner {
    private CyclopsBeamOwner() {}

    static Owner capture(ClientLevel level,int id) {
        if(level==null || Minecraft.getInstance().level!=level ||
                !(level.getEntity(id) instanceof LivingEntity actor) ||
                actor.level()!=level || !actor.isAlive() || actor.isRemoved() || actor.isSpectator()) return null;
        return new Owner(level,actor,id);
    }

    static final class Owner {
        private final WeakReference<ClientLevel> world;
        private final WeakReference<LivingEntity> actor;
        private final int id;

        private Owner(ClientLevel level,LivingEntity entity,int id) {
            world=new WeakReference<>(level);
            actor=new WeakReference<>(entity);
            this.id=id;
        }

        LivingEntity entity() {
            ClientLevel level=world.get();
            LivingEntity live=actor.get();
            return level!=null && live!=null && Minecraft.getInstance().level==level &&
                    live.level()==level && level.getEntity(id)==live && live.isAlive() && !live.isRemoved() && !live.isSpectator()
                    ? live : null;
        }

        boolean valid() { return entity()!=null; }

        boolean same(Owner other) {
            LivingEntity live=entity();
            return live!=null && other!=null && other.entity()==live;
        }
    }
}
