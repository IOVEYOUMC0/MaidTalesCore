package io.github.tlm.converter.content;

import com.google.gson.JsonArray;
import com.google.gson.JsonElement;
import com.google.gson.JsonObject;

import java.io.IOException;
import java.io.StringReader;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.Collection;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;

/** Standalone content-layout regression checks, including optional complete-generator output validation. */
public final class ContentLayoutTest {
    private static int checks;

    public static void main(String[] args) throws Exception {
        Path fixtures = Path.of(args[0]);
        Files.createDirectories(fixtures);
        ContentLayout layout = ContentLayout.read(new StringReader("\ufeffmain:\n  - first\n  - native\n  - shrine\n  - missing\n  - ghost_display\nadvancement:\n  - achievement\n  - missing_icon\nchair:\n  - seat_two\n  - seat_one\n"));
        JsonObject items = new JsonObject();
        item(items, "extra", null);
        JsonObject first = item(items, "first", null);
        first.addProperty("model", "custom:untouched");
        JsonObject nativeBlock = item(items, "native", "craftengine:block_item");
        nativeBlock.getAsJsonObject("behavior").add("block", object("world-data", "unchanged"));
        JsonObject shrine = item(items, "shrine", "furniture_item");
        shrine.getAsJsonObject("behavior").add("furniture", object("model", "better_model"));
        item(items, "ghost_display", null);
        item(items, "gomoku_piece_black", null);
        item(items, "cchess_piece_shuai_red", null);
        item(items, "wchess_piece_king_white", null);
        item(items, "wchess_select", null);
        item(items, "achievement", null);
        item(items, "seat_one", "furniture_item");
        item(items, "seat_two", "furniture_item");
        item(items, "private", null);
        JsonObject arrayBlock = item(items, "array_native", null);
        JsonArray behaviors = new JsonArray();
        behaviors.add(object("type", "extra:behavior"));
        behaviors.add(object("type", "block_item"));
        arrayBlock.add("behavior", behaviors);
        JsonObject original = items.deepCopy();
        JsonObject blocks = new JsonObject();
        blocks.add("custom:root", object("data", "exact"));
        JsonObject furniture = new JsonObject();
        furniture.add(id("native"), object("legacy", "yes"));
        Map<String, Collection<String>> previous = new LinkedHashMap<>();
        previous.put("maid", List.of(id("extra"), id("first"), id("achievement"), id("ghost_display"), id("missing")));
        previous.put("furniture", List.of(id("shrine")));
        previous.put("custom", List.of(id("array_native")));
        Map<String, JsonObject> files = layout.documents(items, blocks, furniture, previous);
        eq(List.of("items.yml", "blocks.yml", "furniture.yml", "displays.yml", "categories.yml"), new ArrayList<>(files.keySet()));
        eq(List.of(id("first"), id("achievement"), id("extra"), id("private")), new ArrayList<>(files.get("items.yml").getAsJsonObject("items").keySet()));
        eq(List.of(id("native"), id("array_native")), new ArrayList<>(files.get("blocks.yml").getAsJsonObject("items").keySet()));
        eq(List.of(id("shrine"), id("seat_two"), id("seat_one")), new ArrayList<>(files.get("furniture.yml").getAsJsonObject("items").keySet()));
        eq(5, files.get("displays.yml").getAsJsonObject("items").size());
        eq(original, items);
        eq(blocks, files.get("blocks.yml").getAsJsonObject("blocks"));
        eq(furniture, files.get("furniture.yml").getAsJsonObject("furniture"));
        JsonObject merged = new JsonObject();
        for (String file : List.of("items.yml", "blocks.yml", "furniture.yml", "displays.yml")) {
            for (Map.Entry<String, JsonElement> entry : files.get(file).getAsJsonObject("items").entrySet()) {
                check(!merged.has(entry.getKey()), "duplicate definition");
                merged.add(entry.getKey(), entry.getValue());
            }
        }
        eq(items, merged);
        JsonObject categories = files.get("categories.yml").getAsJsonObject("categories");
        eq(List.of(id("first"), id("native"), id("shrine"), id("seat_two"), id("seat_one"), id("extra"), id("array_native"), id("achievement")), list(categories, "categories"));
        eq(List.of(id("native"), id("array_native")), list(categories, "block"));
        eq(List.of(id("first"), id("extra")), list(categories, "item"));
        eq(List.of(id("shrine"), id("seat_two"), id("seat_one")), list(categories, "furniture"));
        eq(List.of(id("achievement")), list(categories, "advancement"));
        for (String category : List.of("block", "item", "furniture", "advancement")) {
            JsonObject value = categories.getAsJsonObject(id(category));
            check(value.get("hidden").getAsBoolean(), "hidden subcategory");
            eq("<!i><lang:category.touhou_little_maid." + category + ">", value.get("name").getAsString());
        }
        layout.write(fixtures.resolve("configuration"), items, blocks, furniture, previous);
        for (Map.Entry<String, JsonObject> file : files.entrySet()) {
            eq(CeYamlWriter.toYaml(file.getValue()), Files.readString(fixtures.resolve("configuration").resolve(file.getKey())));
        }
        Path lang = fixtures.resolve("lang");
        Files.createDirectories(lang);
        Files.writeString(lang.resolve("en_us.json"), "{\"existing\":\"Unchanged <text>\"}");
        Files.writeString(lang.resolve("zh_cn.json"), "{\"existing\":\"原文不变\"}");
        ContentLayout.addLanguageKeys(lang);
        eq("Unchanged <text>", ContentPackGenerator.readJson(lang.resolve("en_us.json")).get("existing").getAsString());
        eq("原文不变", ContentPackGenerator.readJson(lang.resolve("zh_cn.json")).get("existing").getAsString());
        for (String locale : List.of("zh_cn", "en_us")) {
            JsonObject values = ContentPackGenerator.readJson(lang.resolve(locale + ".json"));
            for (String category : List.of("block", "item", "furniture", "advancement")) {
                String value = values.get("category.touhou_little_maid." + category).getAsString();
                check(!value.contains("<") && !value.contains("§"), "plain category translation");
            }
            String once = Files.readString(lang.resolve(locale + ".json"));
            ContentLayout.addLanguageKeys(lang);
            eq(once, Files.readString(lang.resolve(locale + ".json")));
        }
        for (String yaml : List.of("main:\nadvancement:\n", "main:\n  - {invalid}\nadvancement:\nchair:\n", "main:\nmain:\nadvancement:\nchair:\n")) {
            try {
                ContentLayout.read(new StringReader(yaml));
                throw new AssertionError("Expected malformed ordering to fail");
            } catch (IOException expected) {
                checks++;
            }
        }
        ContentLayout.load();
        checks++;
        if (args.length >= 2) validateGenerated(Path.of(args[1]));
        System.out.println("ContentLayoutTest PASS: " + checks + " assertions; 0 skipped");
    }

    private static void validateGenerated(Path output) throws Exception {
        Path configuration = output.resolve("content/configuration");
        Map<String, List<String>> definitions = new LinkedHashMap<>();
        Set<String> union = new java.util.LinkedHashSet<>();
        for (String file : List.of("items.yml", "blocks.yml", "furniture.yml", "displays.yml")) {
            String yaml = Files.readString(configuration.resolve(file), StandardCharsets.UTF_8);
            check(yaml.startsWith("items:"), "block YAML configuration");
            List<String> ids = sectionIds(yaml, "items");
            definitions.put(file, ids);
            for (String itemId : ids) check(union.add(itemId), "unique item definition " + itemId);
        }
        check(definitions.get("blocks.yml").equals(List.of(id("snack_cabinet"))), "native block remains native");
        String blocks = Files.readString(configuration.resolve("blocks.yml"));
        check(blocks.contains("      block:\n"), "native definition remains inline");
        String furniture = Files.readString(configuration.resolve("furniture.yml"));
        check(furniture.contains("      furniture:\n"), "furniture definition remains inline");
        check(sectionIds(furniture, "furniture").equals(List.of(id("snack_cabinet"))), "legacy furniture root");
        check(!Files.exists(configuration.resolve("legacy-snack-cabinet.yml")), "no duplicate legacy furniture config");
        List<String> display = definitions.get("displays.yml");
        check(!display.isEmpty(), "display definitions generated");
        for (String itemId : display) check(ContentLayout.isDisplay(itemId), "display partition");
        for (String file : List.of("items.yml", "blocks.yml", "furniture.yml")) {
            for (String itemId : definitions.get(file)) check(!ContentLayout.isDisplay(itemId), "display excluded from " + file);
        }
        String categories = Files.readString(configuration.resolve("categories.yml"));
        Map<String, List<String>> lists = categoryLists(categories);
        List<String> main = lists.get(id("categories"));
        check(main != null && !main.isEmpty(), "main category generated");
        for (String itemId : main) check(union.contains(itemId) && !itemId.startsWith("#") && !ContentLayout.isDisplay(itemId), "valid explicit main item " + itemId);
        ContentLayout order = ContentLayout.load();
        Map<String, JsonObject> available = order.documents(items(union), new JsonObject(), new JsonObject(), Map.of());
        List<String> expectedPrefix = list(available.get("categories.yml").getAsJsonObject("categories"), "categories");
        List<String> chairs = chairIds(output);
        int chairStart = expectedPrefix.size() - chairs.size();
        eq(expectedPrefix.subList(0, chairStart), main.subList(0, chairStart));
        eq(chairs, main.subList(chairStart, chairStart + chairs.size()));
        for (String category : List.of("block", "item", "furniture", "advancement")) {
            List<String> values = lists.get(id(category));
            check(values != null, "required hidden category");
            for (String itemId : values) check(union.contains(itemId), "no missing category ids");
        }
        List<String> advancement = lists.get(id("advancement"));
        eq(advancement, main.subList(main.size() - advancement.size(), main.size()));
        for (String name : List.of("altar_recipes.json", "bed_models.json", "board_models.json", "chair_models.json", "joy_models.json")) {
            check(Files.isRegularFile(output.resolve(name)), "runtime manifest " + name);
        }
        for (String locale : List.of("zh_cn", "en_us")) {
            JsonObject language = ContentPackGenerator.readJson(output.resolve("content/resourcepack/assets/touhou_little_maid/lang/" + locale + ".json"));
            for (String category : List.of("block", "item", "furniture", "advancement")) {
                check(language.has("category.touhou_little_maid." + category), "category translation " + locale);
            }
        }
    }

    private static List<String> chairIds(Path output) throws IOException {
        JsonObject manifest = ContentPackGenerator.readJson(output.resolve("chair_models.json"));
        List<String> ids = new ArrayList<>();
        for (JsonElement chair : manifest.getAsJsonArray("chairs")) ids.add(chair.getAsJsonObject().get("id").getAsString());
        return ids;
    }

    private static List<String> sectionIds(String yaml, String section) {
        List<String> ids = new ArrayList<>();
        boolean inside = false;
        for (String line : yaml.split("\\R")) {
            if (!line.isEmpty() && line.charAt(0) != ' ') inside = line.equals(section + ":");
            if (inside && line.matches("  [a-z0-9_]+:[a-z0-9_./-]+:")) ids.add(line.substring(2, line.length() - 1));
        }
        return ids;
    }

    private static Map<String, List<String>> categoryLists(String yaml) {
        Map<String, List<String>> out = new LinkedHashMap<>();
        String category = null;
        boolean inList = false;
        for (String line : yaml.split("\\R")) {
            if (line.matches("  [a-z0-9_]+:[a-z0-9_./-]+:")) {
                category = line.substring(2, line.length() - 1);
                out.put(category, new ArrayList<>());
                inList = false;
            } else if (line.equals("    list:")) {
                inList = true;
            } else if (inList && line.startsWith("      - ")) {
                out.get(category).add(line.substring(8).replace("\"", ""));
            }
        }
        return out;
    }

    private static JsonObject items(Collection<String> ids) {
        JsonObject out = new JsonObject();
        ids.forEach(value -> out.add(value, new JsonObject()));
        return out;
    }

    private static JsonObject item(JsonObject items, String path, String behavior) {
        JsonObject value = new JsonObject();
        value.add("data", object("item_name", "<!i><lang:test." + path + ">"));
        if (behavior != null) value.add("behavior", object("type", behavior));
        items.add(id(path), value);
        return value;
    }

    private static JsonObject object(String key, String value) {
        JsonObject out = new JsonObject();
        out.addProperty(key, value);
        return out;
    }

    private static List<String> list(JsonObject categories, String category) {
        List<String> out = new ArrayList<>();
        categories.getAsJsonObject(id(category)).getAsJsonArray("list").forEach(value -> out.add(value.getAsString()));
        return out;
    }

    private static String id(String path) { return "touhou_little_maid:" + path; }
    private static void check(boolean ok, String message) {
        if (!ok) throw new AssertionError(message);
        checks++;
    }
    private static void eq(Object expected, Object actual) {
        if (!expected.equals(actual)) throw new AssertionError("Expected " + expected + " but got " + actual);
        checks++;
    }
}
