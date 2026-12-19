package io.github.tlm.folia.open;

import com.google.gson.JsonArray;
import com.google.gson.JsonObject;
import com.google.gson.JsonParser;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.util.EnumMap;
import java.util.LinkedHashMap;
import java.util.Map;

/** 生成区只发布启用模型的预览；同版升级时只替换仍等于旧默认值的内容。 */
final class GarageKitAssets {
    static final String ASSETS = "resourcepack/assets/touhou_little_maid";
    private static final String FURNITURE = "configuration/furniture.yml";
    private static final String ICON = ASSETS + "/models/item/garage_kit_icon.json";
    private static final String KIT = "  touhou_little_maid:garage_kit:\n";

    enum Preview {
        GARAGE("garage-icons", "garage_kit", "garage_kit_preview", "touhou_little_maid:item/garage_kit_icon"),
        MAID("maid-icons", "maid_model", "maid_model_preview", "minecraft:item/armor_stand");

        final String images, directory, selector, fallback;

        Preview(String images, String folder, String selector, String fallback) {
            this.images = images;
            this.directory = "item/" + folder + "/";
            this.selector = "items/" + selector + ".json";
            this.fallback = fallback;
        }

        private String id(String key) {
            return "touhou_little_maid:" + directory + key;
        }

        Path texture(Path root, String key) {
            return root.resolve("textures").resolve(directory + key + ".png");
        }

        private Path definition(Path root, String key) {
            return root.resolve("models").resolve(directory + key + ".json");
        }

        void define(Path root, String key) throws IOException {
            write(definition(root, key), "{\"parent\":\"minecraft:item/generated\",\"textures\":{\"layer0\":\""
                    + id(key) + "\"}}");
        }
    }

    // 两个选择器共用同一组模型 ID 和资源键，渲染、哈希和 PNG 解码在锁外执行。
    private static Map<String, String> imports = Map.of();
    private static Map<String, String> bundled = Map.of();
    private static Path installedRoot;

    private GarageKitAssets() {}

    static void install(Path jar, Path content, ModelAssetFilter.Selection selection) throws IOException {
        Path root = content.resolve(ASSETS).toAbsolutePath().normalize();
        Map<String, String> defaults = new LinkedHashMap<>();
        for (Preview preview : Preview.values()) {
            Files.createDirectories(root.resolve("textures").resolve(preview.directory));
        }
        for (var element : selection.manifest()) {
            var entry = element.getAsJsonObject();
            if (!"maid".equals(entry.get("kind").getAsString())) continue;
            String key = entry.get("key").getAsString();
            String id = entry.get("model_id").getAsString();
            if (!key.matches("tlm_maid_[a-z0-9_.-]+")) throw new IOException("Invalid preview key " + key);
            for (Preview preview : Preview.values()) {
                Path source = jar.resolve(preview.images).resolve(key + ".png");
                Path dest = preview.texture(root, key);
                if (!Files.isRegularFile(dest) || Files.mismatch(source, dest) != -1) {
                    Files.copy(source, dest, StandardCopyOption.REPLACE_EXISTING);
                }
                preview.define(root, key);
            }
            defaults.put(id, key);
        }
        if (!defaults.containsKey("touhou_little_maid:hakurei_reimu")) {
            throw new IOException("Missing default garage kit preview");
        }
        synchronized (GarageKitAssets.class) {
            Map<String, String> current = root.equals(installedRoot) ? imports : Map.of();
            writeSelectors(root, defaults, current);
            installedRoot = root;
            bundled = defaults;
            imports = current;
        }

        // 只回收当前 JAR 管理且本次停用的包，不扫描或删除服主自有预览。
        for (String file : selection.excludedFiles()) {
            if (!file.matches("tlm_maid_[a-z0-9_.-]+\\.bbmodel")) continue;
            String key = file.substring(0, file.length() - ".bbmodel".length());
            for (Preview preview : Preview.values()) {
                if (!Files.isRegularFile(jar.resolve(preview.images).resolve(key + ".png"))) continue;
                Files.deleteIfExists(preview.texture(root, key));
                Files.deleteIfExists(preview.definition(root, key));
            }
        }
        migrate(jar, content);
    }

    static synchronized void publish(Path root, Map<String, String> active) throws IOException {
        if (bundled.isEmpty() || !root.equals(installedRoot)) throw new IOException("Bundled previews are unavailable");
        writeSelectors(root, bundled, active);
        imports = new LinkedHashMap<>(active);
    }

    private static void writeSelectors(Path root, Map<String, String> defaults, Map<String, String> active)
            throws IOException {
        Map<String, String> paths = new LinkedHashMap<>(defaults);
        paths.putAll(active);
        var previous = new EnumMap<Preview, String>(Preview.class);
        var updates = new EnumMap<Preview, String>(Preview.class);
        for (Preview preview : Preview.values()) {
            JsonArray cases = new JsonArray();
            paths.forEach((id, key) -> {
                JsonObject option = new JsonObject();
                option.addProperty("when", id);
                option.add("model", model(preview.id(key)));
                cases.add(option);
            });
            JsonObject select = new JsonObject();
            select.addProperty("type", "minecraft:select");
            select.addProperty("property", "minecraft:custom_model_data");
            select.addProperty("index", 0);
            select.add("cases", cases);
            select.add("fallback", model(preview.fallback));
            JsonObject definition = new JsonObject();
            definition.add("model", select);
            Path path = root.resolve(preview.selector);
            String old = Files.notExists(path) ? null : Files.readString(path);
            String value = definition.toString();
            if (!value.equals(old)) {
                previous.put(preview, old);
                updates.put(preview, value);
            }
        }
        // 先取得两份旧内容。发布中断时回退已替换的选择器，旧图仅在整批成功后才回收。
        var written = new java.util.ArrayList<Preview>();
        try {
            for (var update : updates.entrySet()) {
                PackSettings.write(root.resolve(update.getKey().selector), update.getValue());
                written.add(update.getKey());
            }
        } catch (IOException | RuntimeException failure) {
            for (Preview preview : written) {
                Path path = root.resolve(preview.selector);
                try {
                    String old = previous.get(preview);
                    if (old == null) Files.deleteIfExists(path);
                    else PackSettings.write(path, old);
                } catch (IOException | RuntimeException rollback) {
                    failure.addSuppressed(rollback);
                }
            }
            throw failure;
        }
    }

    private static void write(Path path, String text) throws IOException {
        if (!Files.exists(path) || !Files.readString(path).equals(text)) PackSettings.write(path, text);
    }

    private static JsonObject model(String path) {
        var model = new JsonObject();
        model.addProperty("type", "minecraft:model");
        model.addProperty("model", path);
        return model;
    }

    static void migrate(Path jar, Path content) throws IOException {
        Path config = content.resolve(FURNITURE);
        String installed = Files.readString(config);
        String newline = installed.contains("\r\n") ? "\r\n" : "\n";
        String text = installed.replace("\r\n", "\n");
        String oldBoxes = Files.readString(jar.resolve("legacy-garage-hitboxes.txt")).replace("\r\n", "\n");
        String bundled = Files.readString(jar.resolve("content").resolve(FURNITURE)).replace("\r\n", "\n");
        String old = boxes(text);
        if (oldBoxes.equals(old)) {
            int start = text.indexOf(old, text.indexOf(KIT));
            String updated = text.substring(0, start) + boxes(bundled) + text.substring(start + old.length());
            PackSettings.write(config, updated.replace("\n", newline));
        }
        String previous = "{\"parent\":\"minecraft:item/generated\",\"textures\":{\"layer0\":\"touhou_little_maid:item/entity_placeholder\"}}";
        Path icon = content.resolve(ICON);
        try {
            if (JsonParser.parseString(Files.readString(icon)).equals(JsonParser.parseString(previous))) {
                PackSettings.write(icon, Files.readString(jar.resolve("content").resolve(ICON)));
            }
        } catch (com.google.gson.JsonParseException ignored) {
            // 非默认的外部模型由服主维护。
        }
    }

    private static String boxes(String text) {
        int kit = text.indexOf(KIT);
        if (kit < 0) return "";
        int end = text.indexOf("\n  touhou_little_maid:", kit + KIT.length());
        int start = text.indexOf("            hitboxes:\n", kit);
        int loot = text.indexOf("        loot:\n", kit);
        return start < 0 || loot < start || (end >= 0 && loot > end) ? "" : text.substring(start, loot);
    }
}
