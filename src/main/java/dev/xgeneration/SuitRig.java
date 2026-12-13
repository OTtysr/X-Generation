package dev.xgeneration;

import com.google.gson.*;
import net.minecraft.client.model.geom.PartPose;
import net.minecraft.client.model.geom.builders.*;
import java.io.InputStreamReader;
import java.nio.charset.StandardCharsets;

public final class SuitRig {
    public static LayerDefinition bake(String namespace, String name) {
        String path = "/assets/" + namespace + "/rig/" + name + ".json";
        var stream = SuitRig.class.getResourceAsStream(path);
        if (stream == null) throw new IllegalStateException("Missing regalia model: " + path);
        try (var reader = new InputStreamReader(stream, StandardCharsets.UTF_8)) {
            JsonObject rig = JsonParser.parseReader(reader).getAsJsonObject();
            MeshDefinition mesh = new MeshDefinition();
            addParts(mesh.getRoot(), rig.getAsJsonArray("parts"));
            int textureSize = rig.get("texture_size").getAsInt();
            return LayerDefinition.create(mesh, textureSize, textureSize);
        } catch (java.io.IOException error) {
            throw new IllegalStateException("Cannot read regalia model " + name, error);
        }
    }

    private static void addParts(PartDefinition parent, JsonArray parts) {
        for (var value : parts) {
            JsonObject spec = value.getAsJsonObject();
            CubeListBuilder cubes = CubeListBuilder.create();
            for (var box : spec.getAsJsonArray("cubes")) {
                JsonArray data = box.getAsJsonArray();
                cubes.texOffs(data.get(0).getAsInt(), data.get(1).getAsInt()).addBox(
                        num(data, 2), num(data, 3), num(data, 4), num(data, 5), num(data, 6), num(data, 7),
                        // Optional per-axis fit keeps fractional geometry independent of integer box UVs.
                        data.size() >= 11 ? new CubeDeformation(num(data, 8), num(data, 9), num(data, 10))
                                : new CubeDeformation(data.size() > 8 ? num(data, 8) : 0));
            }
            JsonArray pivot = spec.getAsJsonArray("pivot");
            PartPose pose = PartPose.offsetAndRotation(num(pivot, 0), num(pivot, 1), num(pivot, 2),
                    num(pivot, 3), num(pivot, 4), num(pivot, 5));
            PartDefinition part = parent.addOrReplaceChild(spec.get("name").getAsString(), cubes, pose);
            addParts(part, spec.getAsJsonArray("children"));
        }
    }

    private static float num(JsonArray data, int index) {
        return data.get(index).getAsFloat();
    }

}
