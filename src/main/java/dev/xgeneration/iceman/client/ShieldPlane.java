package dev.xgeneration.iceman.client;

import dev.xgeneration.iceman.RoundShieldGeometry;
import net.minecraft.world.phys.Vec3;
import org.joml.Matrix3f;
import org.joml.Quaternionf;

/** The local XY plane of one shield, shared by the mesh, crack masks and Photon emitters. */
record ShieldPlane(Vec3 right, Vec3 up, Vec3 normal) {
    static ShieldPlane of(Vec3 direction) {
        Vec3 n=direction.normalize();
        return new ShieldPlane(RoundShieldGeometry.right(n),RoundShieldGeometry.up(n),n);
    }

    Quaternionf rotation() {
        // Matrix columns are where local +X,+Y,+Z end up in world coordinates.
        return new Quaternionf().setFromNormalized(new Matrix3f(right.toVector3f(),up.toVector3f(),normal.toVector3f()));
    }

    Vec3 radial(double angle) {
        return right.scale(Math.cos(angle)).add(up.scale(Math.sin(angle)));
    }
}
