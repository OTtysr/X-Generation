package dev.xgeneration.client;

import com.mojang.blaze3d.pipeline.RenderTarget;
import net.minecraftforge.fml.ModList;
import org.lwjgl.opengl.GL11;

import java.lang.reflect.Field;
import java.lang.reflect.Method;

/** Guard just the pinned Photon ABI; do not claim or destroy any OpenGL object here. */
public final class PhotonBloomTextureOwnership {
    private PhotonBloomTextureOwnership() {}

    private record Access(Field owner, Field borrower, Method setBorrowedId) {}
    private static final Access ACCESS = resolve();

    private static Access resolve() {
        if (!ModList.get().getModContainerById("photon")
                .map(c -> "1.1.17".equals(c.getModInfo().getVersion().toString())).orElse(false)) return null;
        try {
            String type = "com.lowdragmc.photon.client.postprocessing.BloomEffect";
            ClassLoader loader = PhotonBloomTextureOwnership.class.getClassLoader();
            Class<?> bloom = Class.forName(type, false, loader);
            Field owner = bloom.getDeclaredField("INPUT"), borrower = bloom.getDeclaredField("TRANSLUCENT_INPUT");
            Method setter = Class.forName(type + "$BloomTarget", false, loader).getMethod("setColorTexture", int.class);
            return owner.trySetAccessible() && borrower.trySetAccessible() ? new Access(owner, borrower, setter) : null;
        } catch (ReflectiveOperationException | RuntimeException | LinkageError unavailable) {
            return null;
        }
    }

    public static void beforeReset() {
        if (ACCESS == null || !ShaderCompat.shaderPackActive()) return;
        try {
            if (!(ACCESS.owner.get(null) instanceof RenderTarget owner)
                    || !(ACCESS.borrower.get(null) instanceof RenderTarget borrower)
                    || owner == borrower || !ACCESS.setBorrowedId.getDeclaringClass().isInstance(borrower)) return;
            int id = owner.getColorTextureId();
            if (id > 0 && borrower.getColorTextureId() == id && GL11.glIsTexture(id)) {
                // INPUT owns this texture. Photon destroys INPUT, creates its replacement,
                // then destroys the borrower. An id recycled by the driver would be deleted twice.
                // Its setter changes only the Java id: normal FBO detach/delete/rebuild stays intact.
                ACCESS.setBorrowedId.invoke(borrower, -1);
            }
        } catch (ReflectiveOperationException | LinkageError unavailable) {
            // Fail open: leave Photon in charge if its runtime ABI differs.
        }
    }
}
