package dev.xgeneration.flight.client;

import com.mojang.blaze3d.vertex.PoseStack;
import dev.xgeneration.XGeneration;
import dev.xgeneration.flight.FlightProfile;
import dev.xgeneration.flight.FlightSnapshot;
import java.util.Objects;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.ConcurrentMap;
import net.minecraft.client.model.PlayerModel;
import net.minecraft.client.player.AbstractClientPlayer;
import net.minecraft.client.renderer.MultiBufferSource;
import net.minecraft.resources.ResourceLocation;

/**
 * Client-only presentation for a registered flight profile, keyed by its complete namespaced ID.
 * A movement provider never silently installs a costume. New profiles receive the shared
 * three-axis humanoid pose with no attachment; a client can opt out of either independently.
 * Register from client setup only, never from a dedicated-server class initializer.
 */
public final class FlightVisuals {
    private FlightVisuals() {}
    public record Frame(AbstractClientPlayer player, FlightProfile profile, FlightSnapshot snapshot, float partialTick) {}

    /** Each hook fires once at its own vanilla stage. Neither hook should draw wings or alter simulation. */
    public interface BodyRig {
        BodyRig NONE = new BodyRig() {};
        default void applyRoot(Frame frame,PoseStack pose,float renderedBodyYaw) {}
        default void applyLimbs(Frame frame,PlayerModel<?> model) {}
        /** True only if this rig owns the airborne vanilla walk samples. */
        default boolean stabilizeGait() {return false;}
    }
    /** Optional player-model-space layer; renderers balance their own PoseStack operations. */
    @FunctionalInterface public interface Attachment {
        Attachment NONE = (ctx,pose,buffers,light,model)->{};
        void render(Frame frame,PoseStack pose,MultiBufferSource buffers,int packedLight,PlayerModel<AbstractClientPlayer> model);
    }
    public record Presentation(BodyRig body,Attachment attachment) {
        public Presentation {Objects.requireNonNull(body,"body"); Objects.requireNonNull(attachment,"attachment");}
    }

    public static final BodyRig HUMANOID = HumanoidFlightBodyRig.INSTANCE;
    private static final Presentation NO_ATTACHMENT = new Presentation(HUMANOID,Attachment.NONE);
    private static final ConcurrentMap<ResourceLocation,Presentation> BY_PROFILE = new ConcurrentHashMap<>();

    static {
        register(XGeneration.id("angel"),HUMANOID,new AuthoredAngelWings());
        register(XGeneration.id("archangel"),HUMANOID,segmentedFeathers(XGeneration.id("textures/entity/angel/metal_feather.png")));
    }

    /** Use only when the new character intentionally has this exact geometry, UVs and animation rig. */
    public static Attachment segmentedFeathers(ResourceLocation texture) {return new FeatheredFlightWings(texture);}

    /** Registration is explicit and rejects competing visual owners of the same profile. */
    public static void register(ResourceLocation profile,BodyRig body,Attachment attachment) {
        if(BY_PROFILE.putIfAbsent(Objects.requireNonNull(profile,"profile"),new Presentation(body,attachment))!=null)
            throw new IllegalArgumentException("Duplicate flight presentation: "+profile);
    }
    /** Caller must resolve a non-null active/appearance profile before asking for presentation. */
    public static Presentation forProfile(ResourceLocation profile) {return BY_PROFILE.getOrDefault(profile,NO_ATTACHMENT);}
}
