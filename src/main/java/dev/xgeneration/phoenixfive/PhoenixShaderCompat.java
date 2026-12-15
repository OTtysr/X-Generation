package dev.xgeneration.phoenixfive;

import java.lang.reflect.Method;

/** Optional Iris/Oculus bridge. Keep both mods out of the required dependency list. */
final class PhoenixShaderCompat {
    private record Bridge(Object api, Method enabled, Method shadow) {}
    private static final Bridge BRIDGE = find();

    private PhoenixShaderCompat() {}

    private static Bridge find() {
        for (String name : new String[] {"net.irisshaders.iris.api.v0.IrisApi", "net.coderbot.iris.api.v0.IrisApi"}) {
            try {
                Class<?> type = Class.forName(name);
                return new Bridge(type.getMethod("getInstance").invoke(null), type.getMethod("isShaderPackInUse"),
                    type.getMethod("isRenderingShadowPass"));
            } catch (ReflectiveOperationException | LinkageError ignored) {
                // Older versions of Oculus/Iris used a different package.
            }
        }
        return null;
    }

    static boolean shaderPackActive() {
        return BRIDGE != null && state(BRIDGE.enabled());
    }

    static boolean shadowPass() {
        return BRIDGE != null && state(BRIDGE.shadow());
    }

    private static boolean state(Method getter) {
        try {
            return Boolean.TRUE.equals(getter.invoke(BRIDGE.api()));
        } catch (ReflectiveOperationException | LinkageError ignored) {
            return false;
        }
    }
}
