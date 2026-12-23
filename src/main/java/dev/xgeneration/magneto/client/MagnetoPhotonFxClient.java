package dev.xgeneration.magneto.client;

import dev.xgeneration.magneto.MagnetoPhotonFxSync;
import java.lang.ref.WeakReference;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.UUID;
import java.util.WeakHashMap;
import net.minecraft.client.Minecraft;
import net.minecraft.client.multiplayer.ClientLevel;
import net.minecraft.client.renderer.texture.TextureAtlasSprite;
import net.minecraft.core.BlockPos;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.phys.Vec3;
import net.minecraft.world.level.block.Block;

/** Client-only scene dispatcher and local material tint; never changes server state. */
public final class MagnetoPhotonFxClient {
    private static final int SILVER = 0xb4bacb;
    private static final int MAX_SPRITES = 128;
    private static final Map<TextureAtlasSprite,Integer> TINTS = new WeakHashMap<>();
    private static final int MAX_TERMINAL_FLIGHTS = 256;
    private static final long TERMINAL_LIFETIME = 40;
    private static final Map<FlightKey,Long> TERMINAL_FLIGHTS = new LinkedHashMap<>();
    private static WeakReference<ClientLevel> flightLevel = new WeakReference<>(null);

    private record FlightKey(UUID owner,int shot) {}

    private MagnetoPhotonFxClient() {}

    public static void accept(MagnetoPhotonFxSync.Frame frame) {
        Minecraft minecraft = Minecraft.getInstance();
        ClientLevel level = minecraft.level;
        var viewer = minecraft.player;
        if (level == null || viewer == null || !level.dimension().location().equals(frame.dimension())) return;

        java.util.ArrayList<MagnetoPhotonFxSync.Cue> returning=null;
        for (var fx : frame.cues()) {
            if (!fx.valid() || !fx.isNear(viewer.position())) continue;
            switch (fx.kind()) {
                case RETRIEVE -> {
                    if(returning==null)returning=new java.util.ArrayList<>();
                    returning.add(fx);
                }
                case CAPTURE -> MagnetoInterceptPhoton.capture(fx.a(),fx.b());
                case HELD -> MagnetoInterceptPhoton.held(fx.id(),fx.a(),fx.b());
                case REFLECT -> MagnetoInterceptPhoton.release(fx.a(),fx.b(),fx.amount());
                case BANK_FEED -> MagnetoGatherPhoton.bankFeed(level,fx.a(),fx.b(),fx.id(),fx.amount());
                case BURST -> MagnetoGatherPhoton.burst(level,fx.a(),fx.b(),fx.amount()/255f,fx.flag());
                case NATURAL_PULL -> {
                    int tint=blockTint(minecraft,level,fx.id(),BlockPos.containing(fx.a()));
                    var rail=MagnetoGatherPhoton.paidBank(level,fx.extra(),fx.a(),fx.b(),tint,fx.paidWeight(),fx.flag());
                    MagnetoGatherPhoton.pullNatural(level,fx.a(),fx.b(),tint,fx.amount()/255f,fx.extra(),fx.flag(),rail);
                }
                case BLOCK_PULL, ITEM_PULL -> {
                    boolean item = fx.kind() == MagnetoPhotonFxSync.Kind.ITEM_PULL;
                    int tint = item ? itemTint(minecraft,level,fx.id()) :
                        blockTint(minecraft,level,fx.id(),BlockPos.containing(fx.a()));
                    var rail=MagnetoGatherPhoton.paidBank(level,fx.extra(),fx.a(),fx.b(),tint,fx.paidWeight(),fx.flag());
                    if (item && fx.amount()==0) {
                        Vec3 palm = fx.b();
                        if (level.getEntity(fx.extra()) instanceof Player caster && caster.isAlive()) {
                            Vec3 visible = rail==null?null:MagnetoGatherPose.airBankPalm(caster,rail==net.minecraft.world.entity.HumanoidArm.RIGHT,1);
                            if(visible==null)visible=MagnetoGatherOrbClient.collectionPoint(caster,1,fx.flag());
                            if (visible.distanceToSqr(palm) < 2.65*2.65) palm = visible;
                        }
                        MagnetoGatherPhoton.itemArrival(level,palm,tint,1,fx.extra(),fx.flag());
                    } else {
                        MagnetoGatherPhoton.pull(level,fx.a(),fx.b(),tint,fx.amount()/255f,item,fx.extra(),fx.flag(),rail);
                    }
                }
            }
        }
        if(returning!=null)MagnetoInterceptPhoton.retrieve(level,returning);
    }

    public static void acceptFlight(MagnetoPhotonFxSync.FlightFrame frame) {
        Minecraft minecraft = Minecraft.getInstance();
        ClientLevel level = minecraft.level;
        var viewer = minecraft.player;
        if (level == null || viewer == null || !level.dimension().location().equals(frame.dimension())) return;

        if (flightLevel.get() != level) {
            TERMINAL_FLIGHTS.clear();
            flightLevel = new WeakReference<>(level);
        }
        long now = level.getGameTime();
        TERMINAL_FLIGHTS.values().removeIf(time -> time <= now);
        for (var fx : frame.cues()) {
            if (!fx.valid()) continue;
            FlightKey key = new FlightKey(fx.caster(),fx.shotId());
            if (TERMINAL_FLIGHTS.containsKey(key)) continue;
            boolean impact = fx.kind() == MagnetoPhotonFxSync.FlightKind.IMPACT;
            boolean finished = impact || fx.kind() == MagnetoPhotonFxSync.FlightKind.CANCEL;
            boolean visible = fx.isNear(viewer.position());
            if (!finished && !visible) continue;
            if (finished) {
                if (TERMINAL_FLIGHTS.size() >= MAX_TERMINAL_FLIGHTS) {
                    var it = TERMINAL_FLIGHTS.keySet().iterator();
                    it.next();
                    it.remove();
                }
                TERMINAL_FLIGHTS.put(key,now+TERMINAL_LIFETIME);
            }
            // Remove an existing model even if the viewer moved outside the FX radius
            // between server routing and client dispatch. Never shatter on cancellation.
            if (finished)
                MagnetoGatherOrbClient.finishFlightTrail(level,fx.shotId(),fx.current(),fx.mass(),visible && impact && fx.contact());
            MagnetoGatherOrbClient.acceptFlight(fx.shotId(),fx.casterId(),fx.caster(),fx.previous(),fx.current(),
                fx.mass(),fx.capacity(),finished);
            if (visible && impact) {
                boolean wall = fx.contact() && fx.surface().block();
                if ((wall || fx.paidHit()) && fx.casterId() == viewer.getId() && fx.caster().equals(viewer.getUUID()))
                    MagnetoImpactRecoil.play(level,viewer,fx.mass(),fx.capacity(),wall,fx.surface().firmness());
                MagnetoGatherPhoton.ballImpact(level,fx.current(),fx.incoming(),fx.mass(),fx.contact(),fx.paidHit(),fx.surface());
            }
        }
    }

    static int blockTint(Minecraft minecraft, ClientLevel level, int id, BlockPos pos) {
        var state = Block.BLOCK_STATE_REGISTRY.byId(id);
        if (state == null || state.isAir()) return SILVER;
        int fallback = state.getMapColor(level,pos).col;
        var sprite = minecraft.getBlockRenderer().getBlockModel(state).getParticleIcon();
        return spriteTint(sprite,fallback == 0 ? SILVER : fallback);
    }

    private static int itemTint(Minecraft minecraft, ClientLevel level, int id) {
        var material = BuiltInRegistries.ITEM.byId(id);
        if (material == null || material == Items.AIR) return SILVER;
        var model = minecraft.getItemRenderer().getModel(new ItemStack(material),level,null,0);
        return spriteTint(model.getParticleIcon(),SILVER);
    }

    private static int spriteTint(TextureAtlasSprite sprite, int fallback) {
        if (sprite == null || "missingno".equals(sprite.contents().name().getPath())) return fallback;
        Integer cached = TINTS.get(sprite);
        if (cached != null) return cached;
        int color;
        try {
            color = sample(sprite);
        } catch (RuntimeException ignored) {
            // Resource-pack/animated models may not expose original pixels; map color stays safe.
            color = -1;
        }
        if (color < 0) return fallback;
        if (TINTS.size() >= MAX_SPRITES) TINTS.clear();
        TINTS.put(sprite,color);
        return color;
    }

    private static int sample(TextureAtlasSprite sprite) {
        int width = sprite.contents().width(), height = sprite.contents().height();
        if (width <= 0 || height <= 0) return -1;
        int sx = Math.min(width,8), sy = Math.min(height,8);
        int r = 0, g = 0, b = 0, total = 0;
        for (int j=0;j<sy;j++) for (int i=0;i<sx;i++) {
            int x = Math.min(width-1,(int)((i+.5)*width/sx));
            int y = Math.min(height-1,(int)((j+.5)*height/sy));
            int pixel = sprite.getPixelRGBA(0,x,y);
            // NativeImage stores this read as ABGR; ignore transparent sprite padding.
            if ((pixel >>> 24) < 136) continue;
            int red = pixel & 255, green = pixel >>> 8 & 255, blue = pixel >>> 16 & 255;
            int high = Math.max(red,Math.max(green,blue)), low = Math.min(red,Math.min(green,blue));
            int weight = 1 + (high-low)/35 + high/80;
            r += red * weight;
            g += green * weight;
            b += blue * weight;
            total += weight;
        }
        if (total == 0) return -1;
        return r/total << 16 | g/total << 8 | b/total;
    }
}
