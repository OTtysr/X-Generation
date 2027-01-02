package dev.xgeneration.storm.client;

import dev.xgeneration.client.PalladiumCapeCompat;
import dev.xgeneration.magneto.MagnetoSuits;

/** Checks the no-addon fallback and the exact public method descriptors against the optional JAR when supplied. */
public final class PalladiumCapeApiContractChecks {
    public static void main(String[] args) throws Exception {
        if (PalladiumCapeCompat.sample(null,0f)!=null)
            throw new AssertionError("unavailable physics must return null");
        for (var style:MagnetoSuits.Style.values()) {
            if (PalladiumCapeCompat.ownsMagnetoCape(null,style))
                throw new AssertionError("unavailable physics must not hide authored cape");
        }
        boolean expectApi=args.length>0 && args[0].equals("with-addon");
        ClassLoader loader=PalladiumCapeCompat.class.getClassLoader();
        if(expectApi) {
            var ctor=Class.forName("dev.xgeneration.client.PalladiumCapeCompat$Api",false,loader).getDeclaredConstructor();
            ctor.setAccessible(true);
            if(ctor.newInstance()==null)throw new AssertionError("external API missing");
            System.out.println("Palladium Capes 1.2.0 Fix optional API signatures resolved (no simulation/game launch).");
        } else {
            try {
                Class.forName("com.palladiumcapes.client.CapeSimulation",false,loader);
                throw new AssertionError("addon unexpectedly on ordinary classpath");
            } catch(ClassNotFoundException expected) {}
            System.out.println("No-addon classpath and all four Magneto native fallbacks passed.");
        }
    }
}