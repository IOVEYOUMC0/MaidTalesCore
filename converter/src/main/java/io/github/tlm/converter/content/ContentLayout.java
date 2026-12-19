package io.github.tlm.converter.content;

import com.google.gson.Gson;
import com.google.gson.GsonBuilder;
import com.google.gson.JsonArray;
import com.google.gson.JsonElement;
import com.google.gson.JsonObject;

import java.io.BufferedReader;
import java.io.IOException;
import java.io.InputStream;
import java.io.InputStreamReader;
import java.io.Reader;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.Collection;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;

/** Orders generated content and separates configuration files without changing inline definitions. */
public final class ContentLayout {
    private static final String NS = ContentPackGenerator.NS;
    private static final Gson JSON = new GsonBuilder().disableHtmlEscaping().setPrettyPrinting().create();
    private static final List<String> OLD_CATEGORIES = List.of("maid", "bauble", "game", "furniture", "model", "admin", "misc");
    private final Map<String, List<String>> order;

    private ContentLayout(Map<String, List<String>> order) {
        this.order = order;
    }

    public static ContentLayout load() throws IOException {
        InputStream input = ContentLayout.class.getClassLoader().getResourceAsStream("content-order.yml");
        if (input == null) throw new IOException("Missing converter resource: content-order.yml");
        try (Reader reader = new InputStreamReader(input, StandardCharsets.UTF_8)) {
            return read(reader);
        }
    }

    /** Reads a controlled YAML document containing top-level scalar lists of item identifiers. */
    static ContentLayout read(Reader input) throws IOException {
        Map<String, List<String>> result = new LinkedHashMap<>();
        BufferedReader reader = new BufferedReader(input);
        String key = null;
        int lineNumber = 0;
        for (String line; (line = reader.readLine()) != null;) {
            lineNumber++;
            if (lineNumber == 1 && line.startsWith("\ufeff")) line = line.substring(1);
            String text = line.strip();
            if (text.isEmpty() || text.startsWith("#")) continue;
            if (!Character.isWhitespace(line.charAt(0)) && text.matches("[a-z][a-z0-9_-]*:")) {
                key = text.substring(0, text.length() - 1);
                if (result.putIfAbsent(key, new ArrayList<>()) != null) {
                    throw new IOException("Duplicate content-order.yml key at line " + lineNumber + ": " + key);
                }
            } else if (key != null && text.startsWith("- ")) {
                String value = text.substring(2).strip();
                if (value.length() >= 2 && ((value.startsWith("\"") && value.endsWith("\""))
                        || (value.startsWith("'") && value.endsWith("'")))) {
                    value = value.substring(1, value.length() - 1);
                }
                if (!value.matches("[a-z0-9_./:-]+")) {
                    throw new IOException("Invalid content-order.yml scalar at line " + lineNumber);
                }
                result.get(key).add(id(value));
            } else {
                throw new IOException("Unsupported content-order.yml syntax at line " + lineNumber);
            }
        }
        for (String required : List.of("main", "advancement", "chair")) {
            if (!result.containsKey(required)) throw new IOException("Missing content-order.yml key: " + required);
        }
        return new ContentLayout(result);
    }

    /** Returns all five configuration documents; input definition objects are retained unchanged. */
    public Map<String, JsonObject> documents(JsonObject items, JsonObject blocks, JsonObject furniture,
                                              Map<String, ? extends Collection<String>> previousCategories) {
        Map<String, JsonObject> partitions = new LinkedHashMap<>();
        for (String key : List.of("item", "block", "furniture", "display")) partitions.put(key, new JsonObject());
        Set<String> advancement = new LinkedHashSet<>(order.get("advancement"));
        LinkedHashSet<String> ids = new LinkedHashSet<>();
        ids.addAll(order.get("main"));
        ids.addAll(order.get("chair"));
        ids.addAll(order.get("advancement"));
        ids.addAll(items.keySet());
        for (String itemId : ids) {
            JsonElement value = items.get(itemId);
            if (value == null) continue;
            partitions.get(kind(itemId, value.getAsJsonObject())).add(itemId, value);
        }

        LinkedHashSet<String> main = new LinkedHashSet<>();
        addVisible(main, order.get("main"), items, Set.of());
        addVisible(main, order.get("chair"), items, Set.of());
        for (Collection<String> entries : previousCategories.values()) {
            addVisible(main, entries, items, Set.of());
        }
        LinkedHashSet<String> visibleAdvancement = new LinkedHashSet<>();
        for (String itemId : order.get("advancement")) {
            if (main.remove(itemId)) visibleAdvancement.add(itemId);
        }
        main.addAll(visibleAdvancement);
        Map<String, LinkedHashSet<String>> lists = new LinkedHashMap<>();
        for (String key : List.of("item", "block", "furniture", "advancement")) lists.put(key, new LinkedHashSet<>());
        for (String itemId : ids) {
            if (!main.contains(itemId)) continue;
            lists.get(advancement.contains(itemId) ? "advancement" : kind(itemId, items.getAsJsonObject(itemId))).add(itemId);
        }
        JsonObject categories = new JsonObject();
        JsonObject root = category(main, "<!i><lang:item_group.touhou_little_maid.main>", "hakurei_gohei", 0, false);
        categories.add(id("categories"), root);
        category(categories, "item", lists.get("item"), "hakurei_gohei", 10);
        category(categories, "block", lists.get("block"), "snack_cabinet", 20);
        category(categories, "furniture", lists.get("furniture"), "chair", 30);
        category(categories, "advancement", lists.get("advancement"), "kill_100", 40);

        Map<String, JsonObject> files = new LinkedHashMap<>();
        files.put("items.yml", object("items", partitions.get("item")));
        JsonObject blockFile = object("items", partitions.get("block"));
        if (blocks != null && !blocks.isEmpty()) {
            blockFile.add("blocks", blocks);
            if (items.entrySet().stream().anyMatch(entry ->
                    hasBehavior(entry.getValue().getAsJsonObject().get("behavior"), MaidBedTable.ITEM_BEHAVIOR))) {
                blockFile.add("block_state_mappings", MaidBedTable.carrierMapping());
            }
        }
        files.put("blocks.yml", blockFile);
        JsonObject furnitureFile = object("items", partitions.get("furniture"));
        if (furniture != null && !furniture.isEmpty()) furnitureFile.add("furniture", furniture);
        files.put("furniture.yml", furnitureFile);
        files.put("displays.yml", object("items", partitions.get("display")));
        files.put("categories.yml", object("categories", categories));
        return files;
    }

    public void write(Path configuration, JsonObject items, JsonObject blocks, JsonObject furniture,
                      Map<String, ? extends Collection<String>> previousCategories) throws IOException {
        Files.createDirectories(configuration);
        for (Map.Entry<String, JsonObject> file : documents(items, blocks, furniture, previousCategories).entrySet()) {
            Files.writeString(configuration.resolve(file.getKey()), CeYamlWriter.toYaml(file.getValue()), StandardCharsets.UTF_8);
        }
    }

    /** Adds plain client translations while preserving every existing key and value. */
    static void addLanguageKeys(Path langDirectory) throws IOException {
        for (String code : List.of("zh_cn", "en_us")) {
            Path file = langDirectory.resolve(code + ".json");
            JsonObject lang = Files.isRegularFile(file) ? ContentPackGenerator.readJson(file) : new JsonObject();
            boolean chinese = code.equals("zh_cn");
            Map<String, String> names = new LinkedHashMap<>();
            names.put("block", chinese ? "方块" : "Blocks");
            names.put("item", chinese ? "物品" : "Items");
            names.put("furniture", chinese ? "家具" : "Furniture");
            names.put("advancement", chinese ? "成就图标" : "Advancement Icons");
            for (Map.Entry<String, String> entry : names.entrySet()) {
                String key = "category." + NS + "." + entry.getKey();
                lang.addProperty(key, entry.getValue());
            }
            Files.createDirectories(langDirectory);
            Files.writeString(file, JSON.toJson(lang), StandardCharsets.UTF_8);
        }
    }

    private static void addVisible(Set<String> out, Collection<String> candidates, JsonObject items, Set<String> advancement) {
        for (String candidate : candidates) {
            String itemId = id(candidate);
            if (items.has(itemId) && !advancement.contains(itemId) && !isDisplay(itemId)) out.add(itemId);
        }
    }

    static boolean isDisplay(String itemId) {
        String path = itemId.substring(itemId.indexOf(':') + 1);
        return path.endsWith("_display") || path.startsWith("gomoku_piece_")
                || path.startsWith("cchess_piece_") || path.startsWith("wchess_piece_") || path.equals("wchess_select");
    }

    private static String kind(String itemId, JsonObject item) {
        if (isDisplay(itemId)) return "display";
        if (hasBehavior(item.get("behavior"), "block_item")
                || hasBehavior(item.get("behavior"), MaidBedTable.ITEM_BEHAVIOR)
                || hasBehavior(item.get("behavior"), "ground_block_item")
                || hasBehavior(item.get("behavior"), "water_block_item")) return "block";
        if (hasBehavior(item.get("behavior"), "furniture_item")) return "furniture";
        return "item";
    }

    private static boolean hasBehavior(JsonElement value, String type) {
        if (value == null) return false;
        if (value.isJsonArray()) {
            for (JsonElement entry : value.getAsJsonArray()) if (hasBehavior(entry, type)) return true;
        } else if (value.isJsonObject()) {
            JsonElement name = value.getAsJsonObject().get("type");
            return name != null && name.isJsonPrimitive()
                    && (name.getAsString().equals(type) || name.getAsString().equals("craftengine:" + type));
        }
        return false;
    }

    private static void category(JsonObject categories, String key, Collection<String> ids, String icon, int priority) {
        categories.add(id(key), category(ids, "<!i><lang:category." + NS + "." + key + ">", icon, priority, true));
    }

    private static JsonObject category(Collection<String> ids, String name, String icon, int priority, boolean hidden) {
        JsonObject out = new JsonObject();
        out.addProperty("priority", priority);
        if (hidden) out.addProperty("hidden", true);
        out.addProperty("name", name);
        out.addProperty("icon", id(icon));
        JsonArray list = new JsonArray();
        ids.forEach(list::add);
        out.add("list", list);
        return out;
    }

    private static JsonObject object(String key, JsonObject value) {
        JsonObject out = new JsonObject();
        out.add(key, value);
        return out;
    }

    private static String id(String value) {
        return value.indexOf(':') < 0 ? NS + ":" + value : value;
    }
}
