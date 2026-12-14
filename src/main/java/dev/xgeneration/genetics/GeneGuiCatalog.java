package dev.xgeneration.genetics;

import dev.xgeneration.SuitRig;
import dev.xgeneration.XGeneration;
import net.minecraft.client.Minecraft;
import net.minecraft.client.model.PlayerModel;
import net.minecraft.client.model.geom.ModelPart;
import net.minecraft.client.model.geom.builders.CubeDeformation;
import net.minecraft.client.model.geom.builders.LayerDefinition;
import net.minecraft.network.chat.Component;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.level.Level;
import net.threetag.palladium.power.PowerManager;
import net.threetag.palladium.power.ability.Ability;
import net.threetag.palladium.power.ability.AbilityConfiguration;
import net.threetag.palladium.util.icon.IIcon;

import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

/**
 * Client-side catalog for Artificial Gene Editor previews:
 * dynamically resolves 3D character models, alternate forms, Palladium abilities, and live inventory counts.
 */
final class GeneGuiCatalog {
    private static final ResourceLocation FALLBACK_SKIN = ResourceLocation.fromNamespaceAndPath("minecraft", "textures/entity/player/wide/steve.png");
    private static final Map<ResourceLocation, List<FormVariant>> FORMS = new HashMap<>();
    private static ModelPart defaultHumanoid;

    record FormVariant(String labelKey, ResourceLocation skin, ModelPart model, float previewScale, float centerY) {}

    record AbilityEntry(Component title, Component description, IIcon icon, int order) {}

    record MaterialStatus(int sampleHave, int primaryHave, int secondaryHave) {
        boolean hasSample() { return sampleHave >= 1; }
        boolean hasPrimary() { return primaryHave >= 2; }
        boolean hasSecondary() { return secondaryHave >= 1; }
    }

    private GeneGuiCatalog() {}

    static List<FormVariant> forms(ResourceLocation profile) {
        return FORMS.computeIfAbsent(profile, GeneGuiCatalog::resolveForms);
    }

    static FormVariant headVariant(ResourceLocation profile) {
        return forms(profile).get(0);
    }

    static List<AbilityEntry> abilities(Level level, ResourceLocation profile) {
        if (level == null || profile == null) return List.of();
        var power = PowerManager.getInstance(level).getPower(profile);
        if (power == null) return List.of();
        List<AbilityEntry> list = new ArrayList<>();
        int fallbackOrder = 0;
        for (AbilityConfiguration cfg : power.getAbilities()) {
            if (Boolean.TRUE.equals(cfg.get(Ability.HIDDEN_IN_GUI)) || Boolean.TRUE.equals(cfg.get(Ability.HIDDEN_IN_BAR))) {
                continue;
            }
            Integer idx = cfg.get(Ability.LIST_INDEX);
            int order = idx != null && idx >= 0 ? idx : 100 + fallbackOrder;
            fallbackOrder++;
            Component title = cfg.getDisplayName();
            var descObj = cfg.get(Ability.DESCRIPTION);
            Component desc = descObj != null ? descObj.get(true) : Component.empty();
            IIcon icon = cfg.get(Ability.ICON);
            list.add(new AbilityEntry(title, desc, icon, order));
        }
        list.sort(Comparator.comparingInt(AbilityEntry::order));
        return list;
    }

    static MaterialStatus materials(Player player, GeneSurvey.Lineage gene) {
        if (player == null || gene == null) return new MaterialStatus(0, 0, 0);
        int sample = 0, primary = 0, secondary = 0;
        for (ItemStack st : player.getInventory().items) {
            if (st.isEmpty()) continue;
            if (GeneSurvey.sampleType(st) == gene) sample += st.getCount();
            if (st.is(gene.primary)) primary += st.getCount();
            if (st.is(gene.secondary)) secondary += st.getCount();
        }
        return new MaterialStatus(sample, primary, secondary);
    }

    private static List<FormVariant> resolveForms(ResourceLocation profile) {
        String ns = profile.getNamespace();
        String path = profile.getPath();

        if (XGeneration.ID.equals(ns) && "phoenix".equals(path)) {
            ModelPart base = bakeRigOrHumanoid(ns, "phoenix");
            return List.of(
                new FormVariant("gui.xgeneration.form.jean", XGeneration.id("textures/armor/phoenix.png"), base, 49.0f, 0.50f),
                new FormVariant("gui.xgeneration.form.dark_phoenix", XGeneration.id("textures/armor/phoenix_red.png"), base, 49.0f, 0.50f)
            );
        }
        if (XGeneration.ID.equals(ns) && "apocalypse".equals(path)) {
            ModelPart normal = bakeRigOrHumanoid(ns, "apocalypse");
            ModelPart giant = bakeRigOrHumanoid(ns, "apocalypse_giant");
            return List.of(
                new FormVariant("gui.xgeneration.form.normal", XGeneration.id("textures/armor/apocalypse.png"), normal, 49.0f, 0.50f),
                new FormVariant("gui.xgeneration.form.giant", XGeneration.id("textures/armor/apocalypse_giant.png"), giant, 29.5f, -0.225f)
            );
        }
        if (XGeneration.ID.equals(ns) && "xavier".equals(path)) {
            return List.of(
                new FormVariant("gui.xgeneration.form.normal", XGeneration.id("textures/entity/xavier_film.png"), humanoid(), 49.0f, 0.50f)
            );
        }
        if (XGeneration.ID.equals(ns) && "quicksilver".equals(path)) {
            ModelPart normal = bakeRigOrHumanoid(ns, "quicksilver");
            ModelPart goggles = bakeRigOrHumanoid(ns, "quicksilver_goggles");
            ResourceLocation tex = XGeneration.id("textures/armor/quicksilver.png");
            return List.of(
                new FormVariant("gui.xgeneration.form.normal", tex, normal, 49.0f, 0.50f),
                new FormVariant("gui.xgeneration.form.goggles", tex, goggles, 49.0f, 0.50f)
            );
        }
        if (XGeneration.ID.equals(ns) && "black_bolt".equals(path)) {
            ModelPart normal = bakeRigOrHumanoid(ns, "black_bolt");
            ModelPart flight = bakeRigOrHumanoid(ns, "black_bolt_flight");
            ResourceLocation tex = XGeneration.id("textures/armor/black_bolt.png");
            return List.of(
                new FormVariant("gui.xgeneration.form.normal", tex, normal, 49.0f, 0.50f),
                new FormVariant("gui.xgeneration.form.flight", tex, flight, 44.0f, 0.50f)
            );
        }
        if (XGeneration.ID.equals(ns) && "scarlet_witch".equals(path)) {
            ModelPart normal = bakeRigOrHumanoid(ns, "scarlet_witch");
            ModelPart chaos = bakeRigOrHumanoid(ns, "scarlet_witch_chaos");
            return List.of(
                new FormVariant("gui.xgeneration.form.normal", XGeneration.id("textures/armor/scarlet_witch.png"), normal, 49.0f, 0.50f),
                new FormVariant("gui.xgeneration.form.chaos", XGeneration.id("textures/armor/scarlet_witch_chaos.png"), chaos, 47.0f, 0.50f)
            );
        }

        ModelPart model = bakeRigOrHumanoid(ns, path);
        ResourceLocation skin = findSkin(ns, path);
        return List.of(new FormVariant("gui.xgeneration.form.normal", skin, model, 49.0f, 0.50f));
    }

    private static ModelPart bakeRigOrHumanoid(String namespace, String name) {
        String rigPath = "/assets/" + namespace + "/rig/" + name + ".json";
        if (SuitRig.class.getResource(rigPath) != null) {
            return SuitRig.bake(namespace, name).bakeRoot();
        }
        return humanoid();
    }

    private static ModelPart humanoid() {
        if (defaultHumanoid == null) {
            defaultHumanoid = LayerDefinition.create(PlayerModel.createMesh(CubeDeformation.NONE, false), 64, 64).bakeRoot();
        }
        return defaultHumanoid;
    }

    private static ResourceLocation findSkin(String namespace, String path) {
        var rm = Minecraft.getInstance().getResourceManager();
        ResourceLocation armor = ResourceLocation.fromNamespaceAndPath(namespace, "textures/armor/" + path + ".png");
        if (rm.getResource(armor).isPresent()) return armor;
        ResourceLocation entity = ResourceLocation.fromNamespaceAndPath(namespace, "textures/entity/" + path + ".png");
        if (rm.getResource(entity).isPresent()) return entity;
        return FALLBACK_SKIN;
    }
}
