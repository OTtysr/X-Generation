package dev.xgeneration.sunspot;

import net.minecraft.network.FriendlyByteBuf;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.phys.Vec3;

/** Only discrete pilot inputs cross the network. Never accept a client velocity. */
record PalmThrust(int hands, int forward, int side, int vertical, int focus) {
    static final PalmThrust OFF = new PalmThrust(0, 0, 0, 0, 0);

    boolean active() { return hands != 0; }
    boolean uses(int slot) { return (hands & (1 << slot)) != 0; }
    PalmThrust withHands(int mask) {
        return mask == 0 ? OFF : new PalmThrust(mask, forward, side, vertical, focus);
    }

    void write(FriendlyByteBuf b) {
        b.writeByte(hands).writeByte(forward).writeByte(side).writeByte(vertical).writeByte(focus);
    }

    static PalmThrust read(FriendlyByteBuf b) {
        int hands = b.readUnsignedByte(), f = b.readByte(), s = b.readByte(), v = b.readByte();
        int focus = b.readUnsignedByte();
        if (hands > SolarFire.BOTH || Math.abs(f)>1 || Math.abs(s)>1 || Math.abs(v)>1
                || (f==0 && s==0 && v==0)) return OFF;
        return new PalmThrust(hands, f, s, v, focus);
    }

    Vec3 velocity(Player p, float pt) {
        Vec3 dir = p.getViewVector(pt).scale(forward)
                .add(SolarAim.screenRight(p.getViewYRot(pt)).scale(side)).add(0, vertical, 0);
        double speed = (.55 + .57 * focus / 255.0) * (hands == SolarFire.BOTH ? 1 : .68);
        return dir.normalize().scale(speed);
    }

    Vec3 exhaust(Player p, int slot, float pt) {
        Vec3 recoil = velocity(p, pt).normalize().reverse();
        double splay = hands == SolarFire.BOTH ? (slot == 0 ? -.16 : .16) : 0;
        return recoil.add(SolarAim.screenRight(p.getViewYRot(pt)).scale(splay)).normalize();
    }
}
