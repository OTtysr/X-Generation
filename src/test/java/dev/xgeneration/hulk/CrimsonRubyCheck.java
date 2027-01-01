package dev.xgeneration.hulk;

import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import java.io.FileReader;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;

/** 离线校验邪神红宝石与两套红坦克专属套装的资源、骨骼共享与语言项完整性。 */
public final class CrimsonRubyCheck {
    private static final Path ASSETS = Path.of("src/main/resources/assets/xgeneration");
    private static final List<String> LEAVES = List.of(
        "helmet_head", "tunic_body", "pants_body", "tunic_right_arm", "tunic_left_arm",
        "pants_right_leg", "pants_left_leg"
    );

    private static void check(boolean cond, String msg) {
        if (!cond) throw new AssertionError("FAIL: " + msg);
    }

    private static JsonObject json(Path path) throws Exception {
        check(Files.isRegularFile(path), "missing " + path);
        try (FileReader reader = new FileReader(path.toFile())) {
            return JsonParser.parseReader(reader).getAsJsonObject();
        }
    }

    public static void main(String[] args) throws Exception {
        JsonObject rubyGeo = json(ASSETS.resolve("geo/item/crimson_ruby_four_cube.geo.json"));
        check(rubyGeo.has("minecraft:geometry"), "ruby geo missing geometry");
        check(Files.isRegularFile(ASSETS.resolve("textures/item/crimson_ruby_four_cube.png")), "ruby texture missing");
        check(Files.isRegularFile(ASSETS.resolve("models/item/crimson_ruby.json")), "ruby model missing");

        JsonObject hulkGeo = json(ASSETS.resolve("geo/entity/hulk.geo.json"));
        var hulkBones = hulkGeo.getAsJsonArray("minecraft:geometry").get(0).getAsJsonObject().getAsJsonArray("bones");
        var hulkPivots = new java.util.HashMap<String, double[]>();
        hulkBones.forEach(e -> {
            JsonObject b = e.getAsJsonObject();
            var p = b.get("pivot").getAsJsonArray();
            hulkPivots.put(b.get("name").getAsString(), new double[]{p.get(0).getAsDouble(), p.get(1).getAsDouble(), p.get(2).getAsDouble()});
        });

        for (JuggernautSuits.Style style : JuggernautSuits.Style.values()) {
            Path geoPath = ASSETS.resolve("geo/armor/juggernaut/" + style.key + ".geo.json");
            Path texPath = ASSETS.resolve("textures/entity/juggernaut/" + style.key + ".png");
            JsonObject geo = json(geoPath);
            check(Files.isRegularFile(texPath), "missing texture for " + style.key);
            var desc = geo.getAsJsonArray("minecraft:geometry").get(0).getAsJsonObject().getAsJsonObject("description");
            check(desc.has("texture_width") && desc.has("texture_height"), "geo description size missing: " + style.key);
            var bones = geo.getAsJsonArray("minecraft:geometry").get(0).getAsJsonObject().getAsJsonArray("bones");
            var byName = new java.util.HashMap<String, JsonObject>();
            int cubes = 0;
            for (var entry : bones) {
                JsonObject b = entry.getAsJsonObject();
                String name = b.get("name").getAsString();
                byName.put(name, b);
                cubes += b.has("cubes") ? b.getAsJsonArray("cubes").size() : 0;
                var p = b.get("pivot").getAsJsonArray();
                double[] expected = hulkPivots.get(name);
                if (expected != null) {
                    check(Math.abs(expected[0] - p.get(0).getAsDouble()) < 1e-3
                            && Math.abs(expected[1] - p.get(1).getAsDouble()) < 1e-3
                            && Math.abs(expected[2] - p.get(2).getAsDouble()) < 1e-3,
                        "bone pivot mismatch with hulk.geo.json: " + style.key + "/" + name);
                }
            }
            check(cubes > 500, style.key + " suit cubes too few: " + cubes);
            for (String leaf : LEAVES) {
                check(byName.containsKey(leaf) && byName.get(leaf).has("cubes"),
                    "missing leaf bone " + style.key + "/" + leaf);
            }
            for (String shared : List.of("root", "body", "head", "right_arm", "left_arm", "right_leg", "left_leg")) {
                check(hulkPivots.containsKey(shared) && byName.containsKey(shared),
                    "missing shared rig bone " + style.key + "/" + shared);
            }
            for (String slot : List.of("helmet", "chestplate", "leggings", "boots")) {
                check(Files.isRegularFile(ASSETS.resolve("models/item/juggernaut_" + style.key + "_" + slot + ".json")),
                    "missing item model for " + style.key + "/" + slot);
                check(Files.isRegularFile(ASSETS.resolve("textures/item/juggernaut_" + style.key + "_" + slot + ".png")),
                    "missing item icon for " + style.key + "/" + slot);
            }
        }

        String[] langFiles = {"zh_cn.json", "en_us.json"};
        for (String lang : langFiles) {
            JsonObject entries = json(ASSETS.resolve("lang/" + lang));
            check(entries.has("item.xgeneration.crimson_ruby"), "ruby name missing in " + lang);
            check(entries.has("item.xgeneration.juggernaut_restricted"), "restriction message missing in " + lang);
            for (JuggernautSuits.Style style : JuggernautSuits.Style.values()) {
                for (String slot : List.of("helmet", "chestplate", "leggings", "boots")) {
                    check(entries.has("item.xgeneration.juggernaut_" + style.key + "_" + slot),
                        "suit name missing in " + lang + ": " + style.key + "/" + slot);
                }
            }
        }
        System.out.println("CrimsonRuby + 2 Juggernaut suit sets: resources, shared rig bones, lang and models PASS");
    }
}
