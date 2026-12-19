package io.github.tlm.converter.content;

import com.google.gson.Gson;
import com.google.gson.GsonBuilder;
import com.google.gson.JsonArray;
import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import com.google.gson.JsonParser;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/** Static Java models and CE definitions for the grave and snack cabinet. */
public final class StaticBlockTable {
    private static final String NS = "touhou_little_maid:";
    private static final Gson JSON = new GsonBuilder().disableHtmlEscaping().setPrettyPrinting().create();
    private static final Map<String, String> GRAVES = new LinkedHashMap<>();
    static {
        GRAVES.put("overworld", "tombstone_overworld");
        GRAVES.put("nether", "tombstone_the_nether");
        GRAVES.put("end", "tombstone_the_end");
    }

    private StaticBlockTable() { }

    static void merge(JsonObject items, JsonObject definitions) {
        definitions.entrySet().forEach(entry -> {
            if (entry.getKey().equals(NS + "snack_cabinet")) {
                items.getAsJsonObject(entry.getKey()).add("behavior", entry.getValue().getAsJsonObject().get("behavior"));
            } else {
                items.add(entry.getKey(), entry.getValue());
            }
        });
    }

    /** Returns only owned item definitions; existing cabinet item data and hand model remain untouched. */
    public static JsonObject generate(Path assets, Path content) throws IOException {
        JsonObject furniture = new JsonObject();
        JsonObject items = generate(assets, content, furniture);
        write(content.resolve("configuration/legacy-snack-cabinet.yml"), object("furniture", furniture));
        return items;
    }

    /** Collects root furniture definitions for the complete configuration layout. */
    static JsonObject generate(Path assets, Path content, JsonObject furniture) throws IOException {
        Path pack = content.resolve("resourcepack/assets/touhou_little_maid");
        JsonObject items = new JsonObject();
        JsonObject graveGeo = read(assets.resolve("models/bedrock/entity/tombstone.json"))
                .getAsJsonArray("minecraft:geometry").get(0).getAsJsonObject();
        JsonObject description = graveGeo.getAsJsonObject("description");
        int width = description.get("texture_width").getAsInt();
        int height = description.get("texture_height").getAsInt();
        Map<String, JsonObject> bones = new LinkedHashMap<>();
        for (JsonElement value : graveGeo.getAsJsonArray("bones")) {
            JsonObject bone = value.getAsJsonObject();
            String name = bone.get("name").getAsString();
            if (bones.put(name, bone) != null) throw new IOException("Duplicate grave bone: " + name);
        }
        if (bones.values().stream().noneMatch(bone -> bone.has("cubes") && !bone.getAsJsonArray("cubes").isEmpty())) {
            throw new IOException("Missing real grave geometry");
        }
        for (JsonObject bone : bones.values()) {
            if (bone.has("parent") && !bones.containsKey(bone.get("parent").getAsString())) {
                throw new IOException("Missing grave parent bone: " + bone.get("parent").getAsString());
            }
        }
        JsonObject variants = new JsonObject();
        for (Map.Entry<String, String> variant : GRAVES.entrySet()) {
            String texture = "bedrock/entity/tombstone/" + variant.getValue();
            copy(assets.resolve("textures/" + texture + ".png"), pack.resolve("textures/" + texture + ".png"));
            JsonArray elements = new JsonArray();
            for (JsonObject bone : bones.values()) {
                if (!bone.has("cubes") || bone.getAsJsonArray("cubes").isEmpty()) continue;
                String model = "block/maid_grave/" + variant.getKey() + "/" + bone.get("name").getAsString();
                String itemId = NS + "maid_grave_" + variant.getKey() + "_" + bone.get("name").getAsString() + "_display";
                JsonArray cubes = new JsonArray();
                double[] pivot = vec(bone, "pivot");
                for (JsonElement value : bone.getAsJsonArray("cubes")) {
                    JsonObject cube = value.getAsJsonObject();
                    if (cube.has("rotation")) throw new IOException("Grave cube rotation needs its own static group");
                    cubes.add(cube(cube, pivot, width, height, bone.has("mirror") && bone.get("mirror").getAsBoolean()));
                }
                JsonObject modelJson = object("textures", object("0", NS + texture, "particle", NS + texture), "elements", cubes);
                write(pack.resolve("models/" + model + ".json"), modelJson);
                items.add(itemId, object("data", object("item_name", "<!i><lang:entity.touhou_little_maid.tombstone>"),
                        "model", object("type", "minecraft:model", "path", NS + model)));
                List<JsonObject> chain = new ArrayList<>();
                JsonObject cursor = bone;
                while (cursor != null) {
                    if (chain.contains(cursor)) throw new IOException("Cyclic grave bone hierarchy");
                    chain.add(cursor);
                    cursor = cursor.has("parent") ? bones.get(cursor.get("parent").getAsString()) : null;
                }
                double[] position = map(pivot);
                double[] quaternion = {0, 0, 0, 1};
                for (int i = 0; i < chain.size(); i++) {
                    JsonObject parent = chain.get(i);
                    double[] rotation = vec(parent, "rotation");
                    double[] q = multiply(axis(2, rotation[2]), multiply(axis(1, -rotation[1]), axis(0, -rotation[0])));
                    double[] center = map(vec(parent, "pivot"));
                    position = add(rotate(q, subtract(position, center)), center);
                    quaternion = multiply(q, quaternion);
                }
                // CE reflects the local X offset at yaw zero. The item renderer also
                // applies a half turn about Y inside the display's left rotation.
                double[] displayRotation = multiply(quaternion, axis(1, 180));
                elements.add(object("type", "item_display", "item", itemId,
                        "position", array(-position[0] / 16, position[1] / 16, position[2] / 16),
                        "rotation", array(displayRotation), "display_context", "none"));
            }
            JsonArray hitboxes = new JsonArray();
            hitboxes.add(object("type", "interaction", "position", "0,0,0", "width", 0.82, "height", 1.35,
                    "interactive", true));
            variants.add(variant.getKey(), object("elements", elements, "hitboxes", hitboxes));
        }
        // 尸体移除前的占位变体：没有显示元素与碰撞/交互箱，玩家看不到也点不到，
        // 但 CE 仍保留家具实体与持久数据；物品在该变体期间写入，尸体移除后再切到维度变体。
        variants.add("hidden", object("elements", new JsonArray(), "hitboxes", new JsonArray()));
        items.add(NS + "maid_grave", object("data", object("item_name", "<!i><lang:entity.touhou_little_maid.tombstone>"),
                "model", object("type", "minecraft:model", "path", NS + "block/maid_grave/overworld/main"),
                "behavior", object("type", "furniture_item", "furniture", object(
                        "settings", object("item", NS + "maid_grave"), "variants", variants))));

        // The root is the block. Derive each removable glass cover from its own Bedrock bone.
        JsonObject snackGeo = read(assets.resolve("models/bedrock/block/snack_cabinet.json"))
                .getAsJsonArray("minecraft:geometry").get(0).getAsJsonObject();
        JsonObject root = null;
        for (JsonElement value : snackGeo.getAsJsonArray("bones")) {
            if (value.getAsJsonObject().get("name").getAsString().equals("root")) root = value.getAsJsonObject();
        }
        if (root == null || root.getAsJsonArray("cubes").isEmpty()) throw new IOException("Missing real snack cabinet root geometry");
        JsonObject hand = read(assets.resolve("models/item/snack_cabinet_in_hand.json"));
        if (!hand.has("elements") || hand.getAsJsonArray("elements").isEmpty()) throw new IOException("Empty snack cabinet hand geometry");
        JsonArray rootCubes = root.getAsJsonArray("cubes");
        if (rootCubes.size() != 1 || !java.util.Arrays.equals(vec(rootCubes.get(0).getAsJsonObject(), "size"), new double[]{16, 16, 16})) {
            throw new IOException("Snack cabinet root changed; update static block conversion");
        }
        // This model is the source's static Java rendition of that same root, including per-face UV orientation.
        JsonObject blockModel = hand.deepCopy();
        blockModel.remove("display");
        blockModel.addProperty("parent", "minecraft:block/block");
        blockModel.getAsJsonObject("textures").addProperty("particle", NS + "bedrock/block/snack_cabinet");
        write(pack.resolve("models/block/snack_cabinet.json"), blockModel);
        copy(assets.resolve("textures/bedrock/block/snack_cabinet.png"), pack.resolve("textures/bedrock/block/snack_cabinet.png"));
        items.add(NS + "snack_cabinet_display", object("model", object("type", "minecraft:model", "path", NS + "block/snack_cabinet")));
        for (String variant : new String[]{"half", "full"}) {
            String path = "snack_cabinet_" + variant;
            write(pack.resolve("models/block/" + path + ".json"), coverModel(snackGeo, variant));
            items.add(NS + path + "_display", object("model", object("type", "minecraft:model", "path", NS + "block/" + path)));
        }
        items.add(NS + "snack_cabinet", object("behavior", snackBehavior()));
        furniture.add(NS + "snack_cabinet", legacyCabinet());
        return items;
    }

    private static JsonObject legacyCabinet() {
        JsonArray elements = new JsonArray();
        elements.add(object("type", "item_display", "item", NS + "snack_cabinet_display", "translation", "0,0.5,0"));
        JsonArray hitboxes = new JsonArray();
        hitboxes.add(object("type", "shulker", "position", "0,0,0", "scale", 1,
                "interactive", true, "invisible", true, "blocks_building", true));
        return object("settings", object("item", NS + "snack_cabinet"),
                "variants", object("ground", object("elements", elements, "hitboxes", hitboxes)),
                "loot", object("template", "default:loot_table/furniture", "arguments", object("item", NS + "snack_cabinet")));
    }

    private static JsonObject snackBehavior() {
        JsonObject appearances = new JsonObject();
        JsonObject variants = new JsonObject();
        String[] directions = {"north", "east", "south", "west"};
        String[] covers = {"none", "half", "full"};
        for (int i = 0; i < directions.length; i++) {
            for (String cover : covers) {
                String name = directions[i] + "-" + cover;
                JsonObject appearance = object("auto_state", "note_block",
                        "model", object("path", NS + "block/snack_cabinet", "y", i * 90));
                if (!cover.equals("none")) {
                    appearance.add("entity_renderer", object("type", "item_display",
                            "item", NS + "snack_cabinet_" + cover + "_display",
                            "position", "0.5,1.5,0.5", "display_context", "none", "yaw", -90 * i));
                }
                appearances.add(name, appearance);
                variants.add("facing=" + directions[i] + ",cover=" + cover, object("appearance", name));
            }
        }
        // 两个行为必须共存：存储行为负责 27 格与比较器，罩子行为只读写 cover 状态。
        JsonArray behaviors = new JsonArray();
        behaviors.add(object("type", NS + "snack_cabinet", "rows", 3,
                "title", "<lang:block.touhou_little_maid.snack_cabinet>", "data-key", NS + "snack_cabinet",
                "allow-input", true, "allow-output", true, "has-signal", true,
                "sounds", object("open", "minecraft:block.barrel.open", "close", "minecraft:block.barrel.close")));
        behaviors.add(object("type", NS + "snack_stand"));
        return object("type", "block_item", "block", object(
                "loot", object("template", "default:loot_table/self"),
                "settings", object("hardness", 2.5, "resistance", 2.5, "push_reaction", "immoveable",
                        "is_suffocating", true, "is_redstone_conductor", true, "instrument", "bass",
                        "tags", array("minecraft:mineable/axe"), "sounds", object(
                                "break", "minecraft:block.wood.break", "place", "minecraft:block.wood.place",
                                "hit", "minecraft:block.wood.hit", "step", "minecraft:block.wood.step", "fall", "minecraft:block.wood.fall")),
                "behaviors", behaviors,
                "states", object("properties", object(
                                "facing", object("type", "4-direction", "default", "north"),
                                "cover", object("type", "string", "values", array("none", "half", "full"), "default", "none")),
                        "appearances", appearances, "variants", variants)));
    }

    // Center the display at pixel (0,24,0). Preserve the inner/outer shells, including
    // the negative dimensions and inset faces of the transparent panes.
    private static JsonObject coverModel(JsonObject geo, String name) throws IOException {
        var desc = geo.getAsJsonObject("description");
        double uScale = 16d / desc.get("texture_width").getAsInt();
        double vScale = 16d / desc.get("texture_height").getAsInt();
        JsonArray elements = new JsonArray();
        for (var part : geo.getAsJsonArray("bones")) {
            var bone = part.getAsJsonObject();
            if (!name.equals(bone.get("name").getAsString())) continue;
            for (var value : bone.getAsJsonArray("cubes")) {
                var cube = value.getAsJsonObject();
                double[] origin = vec(cube, "origin"), size = vec(cube, "size");
                double inset = cube.has("inflate") ? cube.get("inflate").getAsDouble() : 0;
                double[] from = {8, -16, 8}, to = from.clone();
                for (int i = 0; i < 3; i++) {
                    double x = origin[i] - inset, y = origin[i] + size[i] + inset;
                    from[i] += Math.min(x, y);
                    to[i] += Math.max(x, y);
                }
                JsonObject faces = new JsonObject();
                for (var entry : cube.getAsJsonObject("uv").entrySet()) {
                    var field = entry.getValue().getAsJsonObject();
                    var uv = vec2(field.getAsJsonArray("uv"));
                    var wh = vec2(field.getAsJsonArray("uv_size"));
                    double u = uv[0] * uScale, v = uv[1] * vScale;
                    double u1 = (uv[0] + wh[0]) * uScale, v1 = (uv[1] + wh[1]) * vScale;
                    boolean vertical = entry.getKey().equals("up") || entry.getKey().equals("down");
                    JsonObject face = object("uv", vertical ? array(u1, v1, u, v) : array(u, v, u1, v1), "texture", "#0");
                    if (field.has("uv_rotation")) face.add("rotation", field.get("uv_rotation"));
                    faces.add(entry.getKey(), face);
                }
                var element = object("from", array(from), "to", array(to), "faces", faces, "shade", false);
                if (cube.has("rotation")) {
                    var pivot = vec(cube, "pivot");
                    var rotation = vec(cube, "rotation");
                    if (rotation[1] != 0 || rotation[2] != 0 || Math.abs(rotation[0]) != 45) {
                        throw new IOException("Unsupported cabinet cover rotation");
                    }
                    // Bedrock and item-model X rotations have opposite signs. Both
                    // panes slope into the case and meet the frame at the same edge.
                    element.add("rotation", object("angle", -rotation[0], "axis", "x",
                            "origin", array(pivot[0] + 8, pivot[1] - 16, pivot[2] + 8)));
                }
                elements.add(element);
            }
        }
        if (elements.isEmpty()) throw new IOException("Missing cabinet cover " + name);
        return object("textures", object("0", NS + "bedrock/block/snack_cabinet"), "elements", elements);
    }

    private static JsonObject cube(JsonObject cube, double[] pivot, int width, int height, boolean mirror) throws IOException {
        double[] origin = vec(cube, "origin");
        double[] size = vec(cube, "size");
        double inflate = cube.has("inflate") ? cube.get("inflate").getAsDouble() : 0;
        double[] lo = new double[3];
        double[] hi = new double[3];
        boolean insetDecal = size[2] == 0 && inflate < 0;
        for (int i = 0; i < 3; i++) {
            double a = origin[i] - inflate;
            double b = origin[i] + size[i] + inflate;
            // The grave emblem uses a contracted north face. Sorting the inverted
            // depth would put a second face ten pixels out in front of the stone.
            if (insetDecal && i == 2) b = a;
            if (i == 0) { a = -a; b = -b; }
            double p = i == 0 ? -pivot[i] : pivot[i];
            lo[i] = 8 + Math.min(a, b) - p;
            hi[i] = 8 + Math.max(a, b) - p;
            if (lo[i] < -16 || hi[i] > 32) throw new IOException("Static group exceeds vanilla model bounds");
        }
        if (!cube.get("uv").isJsonArray()) throw new IOException("Grave requires box UV");
        double[] uv = vec2(cube.getAsJsonArray("uv"));
        double u = uv[0], v = uv[1], w = Math.abs(Math.floor(size[0])), h = Math.abs(Math.floor(size[1])), d = Math.abs(Math.floor(size[2]));
        Map<String, double[]> rects = new LinkedHashMap<>();
        rects.put("north", new double[]{u + d, v + d, u + d + w, v + d + h});
        rects.put("east", new double[]{u, v + d, u + d, v + d + h});
        rects.put("south", new double[]{u + d + w + d, v + d, u + d + w + d + w, v + d + h});
        rects.put("west", new double[]{u + d + w, v + d, u + d + w + d, v + d + h});
        rects.put("up", new double[]{u + d + w, v + d, u + d, v});
        rects.put("down", new double[]{u + d + w + w, v, u + d + w, v + d});
        boolean mirrored = cube.has("mirror") ? cube.get("mirror").getAsBoolean() : mirror;
        if (mirrored) {
            double[] east = rects.get("east");
            rects.put("east", rects.get("west"));
            rects.put("west", east);
            for (double[] rect : rects.values()) { double x = rect[0]; rect[0] = rect[2]; rect[2] = x; }
        }
        JsonObject faces = new JsonObject();
        for (Map.Entry<String, double[]> face : rects.entrySet()) {
            if (insetDecal && !face.getKey().equals("north")) continue;
            double[] rect = face.getValue();
            for (int i = 0; i < 4; i++) rect[i] *= 16.0 / (i % 2 == 0 ? width : height);
            faces.add(face.getKey(), object("uv", array(rect), "texture", "#0"));
        }
        return object("from", array(lo), "to", array(hi), "faces", faces);
    }

    private static double[] axis(int axis, double degrees) {
        double[] q = {0, 0, 0, Math.cos(Math.toRadians(degrees) / 2)};
        q[axis] = Math.sin(Math.toRadians(degrees) / 2);
        return q;
    }

    private static double[] multiply(double[] a, double[] b) {
        return new double[]{a[3]*b[0]+a[0]*b[3]+a[1]*b[2]-a[2]*b[1],
                a[3]*b[1]-a[0]*b[2]+a[1]*b[3]+a[2]*b[0],
                a[3]*b[2]+a[0]*b[1]-a[1]*b[0]+a[2]*b[3],
                a[3]*b[3]-a[0]*b[0]-a[1]*b[1]-a[2]*b[2]};
    }

    private static double[] rotate(double[] q, double[] v) {
        double[] out = multiply(multiply(q, new double[]{v[0], v[1], v[2], 0}), new double[]{-q[0], -q[1], -q[2], q[3]});
        return new double[]{out[0], out[1], out[2]};
    }

    private static double[] map(double[] v) { return new double[]{-v[0], v[1], v[2]}; }
    private static double[] add(double[] a, double[] b) { return new double[]{a[0]+b[0], a[1]+b[1], a[2]+b[2]}; }
    private static double[] subtract(double[] a, double[] b) { return new double[]{a[0]-b[0], a[1]-b[1], a[2]-b[2]}; }
    private static double[] vec(JsonObject object, String key) {
        if (!object.has(key)) return new double[3];
        JsonArray a = object.getAsJsonArray(key);
        return new double[]{a.get(0).getAsDouble(), a.get(1).getAsDouble(), a.get(2).getAsDouble()};
    }
    private static double[] vec2(JsonArray a) { return new double[]{a.get(0).getAsDouble(), a.get(1).getAsDouble()}; }

    private static JsonArray array(double... values) {
        JsonArray out = new JsonArray();
        for (double value : values) out.add(Math.rint(value * 1e9) / 1e9);
        return out;
    }
    private static JsonArray array(String... values) {
        JsonArray out = new JsonArray();
        for (String value : values) out.add(value);
        return out;
    }
    private static JsonObject object(Object... pairs) {
        JsonObject out = new JsonObject();
        for (int i = 0; i < pairs.length; i += 2) out.add((String) pairs[i], JSON.toJsonTree(pairs[i + 1]));
        return out;
    }
    private static JsonObject read(Path path) throws IOException {
        return JsonParser.parseString(Files.readString(path, StandardCharsets.UTF_8)).getAsJsonObject();
    }
    private static void write(Path path, JsonObject data) throws IOException {
        Files.createDirectories(path.getParent());
        String text = path.getFileName().toString().endsWith(".yml")
                ? CeYamlWriter.toYaml(data) : JSON.toJson(data) + "\n";
        Files.writeString(path, text, StandardCharsets.UTF_8);
    }
    private static void copy(Path source, Path target) throws IOException {
        Files.createDirectories(target.getParent());
        Files.copy(source, target, StandardCopyOption.REPLACE_EXISTING);
    }

    /** Generates an isolated fragment for the installed-pack migration tool. */
    public static void main(String[] args) throws IOException {
        if (args.length != 2) throw new IllegalArgumentException("StaticBlockTable <assets> <content output>");
        Path output = Path.of(args[1]);
        JsonObject items = generate(Path.of(args[0]), output);
        write(output.resolve("configuration/static-fragment.json"), object("items", items));
    }
}
