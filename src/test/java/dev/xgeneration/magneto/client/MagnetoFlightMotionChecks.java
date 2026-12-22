package dev.xgeneration.magneto.client;

import net.minecraft.world.phys.Vec3;

/** Run on the offline development classpath. No game, world, renderer or network required. */
public final class MagnetoFlightMotionChecks {
    static final double EPS = 1e-7;
    static void check(boolean ok, String message) { if (!ok) throw new AssertionError(message); }

    public static void main(String... args) {
        for (double speed : new double[]{1.15, 1.5}) {
            for (int fps : new int[]{30, 60, 144}) {
                stream(speed, fps, false);
                stream(speed, fps, true);
            }
        }
        System.out.println("OK: 12 trajectories (30/60/144 FPS, regular + jitter/batched, two masses)");
    }

    static void stream(double speed, int fps, boolean jitter) {
        double time = 16_000_000.75;
        var o = new Vec3(-328.25, 67.123, 4123.48);
        var dir = new Vec3(-.7, .33, -.46).normalize();
        var f = new MagnetoFlightMotion(o);
        check(!f.step(o, o, time) && f.center(time).equals(o), "zero launch");
        double[] delivery = jitter ? new double[]{.13, 1.08, 3.22, 3.22, 3.41, 6.99, 6.99, 7.21, 8.08, 9.22}
                                   : new double[]{0,1,2,3,4,5,6,7,8,9};
        int n = 0; double last = 0;
        for (int frame=0; frame<=fps; frame++) {
            double tick = frame * 20. / fps;
            while (n<delivery.length && delivery[n]<=tick) {
                double t = time + delivery[n];
                Vec3 start = o.add(dir.scale(n*speed)), end = o.add(dir.scale((n+1)*speed));
                Vec3 before = f.center(t);
                check(f.step(start,end,t), "fresh step");
                check(before.distanceTo(f.center(t))<EPS, "discontinuous arrival or burst");
                check(!f.step(start,end,t), "duplicate accepted");
                if (n>0) check(!f.step(o.add(dir.scale((n-1)*speed)), start,t), "stale step accepted");
                n++;
            }
            Vec3 pos = f.center(time+tick);
            double d = pos.subtract(o).dot(dir);
            check(d>=last-EPS && d<=n*speed+EPS, "rewind or beyond confirmed endpoint");
            check(d-last<=1.65*speed*(20./fps)+EPS, "frame jump");
            if(!jitter && tick>=2 && tick<=9)
                check(d>last+EPS, "ordinary flight stalled");
            check(pos.distanceTo(o.add(dir.scale(d)))<EPS, "off trajectory");
            last=d;
        }
        check(f.center(time+100).distanceTo(o.add(dir.scale(delivery.length*speed)))<EPS, "dropped final update");
    }
}
