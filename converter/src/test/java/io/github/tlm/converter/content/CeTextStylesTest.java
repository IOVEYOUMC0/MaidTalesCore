package io.github.tlm.converter.content;

import com.google.gson.Gson;
import com.google.gson.JsonArray;
import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import com.google.gson.JsonParser;

import java.nio.file.Files;
import java.nio.file.Path;
import java.util.LinkedHashMap;
import java.util.Map;

/** Standalone regression checks; accepts a build-directory path for generated fixtures. */
public final class CeTextStylesTest {
    private static int checks;

    public static void main(String[] args) throws Exception {
        Path dir = Path.of(args[0]);
        Files.createDirectories(dir);
        JsonObject zh = new JsonObject();
        JsonObject en = new JsonObject();
        put(zh, "item.touhou_little_maid.explosion_protect_bauble", "§6爆炸保护饰品");
        put(en, "item.touhou_little_maid.explosion_protect_bauble", "§6Explosion Protect Bauble");
        put(zh, "tooltips.touhou_little_maid.bauble.desc", "§a[女仆饰品]");
        put(en, "tooltips.touhou_little_maid.bauble.desc", "§a[Maid Bauble]");
        put(zh, "tooltips.touhou_little_maid.bauble.usage", "使用说明");
        put(en, "tooltips.touhou_little_maid.bauble.usage", "Usage");
        put(zh, "tooltips.touhou_little_maid.backpack.desc", "§6[女仆背包]");
        put(zh, "tooltips.touhou_little_maid.backpack.usage", "背包说明");
        put(zh, "tooltips.touhou_little_maid.trumpet.desc.usage", "召回女仆");
        put(en, "tooltips.touhou_little_maid.trumpet.desc.note", "Warning");
        put(zh, "tooltips.touhou_little_maid.trumpet.desc.note", "§c警告");
        // 模组码用 DARK_GREEN / DARK_RED，语言文件没有颜色码时以代码为准
        put(zh, "tooltips.touhou_little_maid.camera.desc", "能够拍摄女仆");
        put(zh, "tooltips.touhou_little_maid.advancement_icon.desc", "仅用于进度图标显示的物品");
        put(zh, "tooltips.touhou_little_maid.smart_slab.maid_name.unknown_line", "女仆名称：未知");
        put(zh, "tooltips.touhou_little_maid.smart_slab.desc", "放置后生成女仆");
        put(zh, "custom.key", "§b中文");
        put(en, "custom.key", "§cEnglish");
        put(zh, "en.only.color", "无颜色");
        put(en, "en.only.color", "§eEnglish explicit color");
        put(en, "format.key", "§6§lBold Name");
        put(zh, "block.touhou_little_maid.block_name", "§6方块");
        JsonObject fr = new JsonObject();
        put(fr, "foreign", "§K§L§M§N§O§R§Atexte §x§1§2§a§b§c§dhex §#12abcdRGB %%s %1$s\nline");
        put(fr, "malformed", "§Haz click §");
        JsonObject nested = new JsonObject();
        nested.addProperty("inside", "§aNested");
        fr.add("nested", nested);
        JsonArray array = new JsonArray();
        array.add("§7Array");
        fr.add("array", array);
        write(dir, "zh_cn", zh);
        write(dir, "en_us", en);
        write(dir, "fr_fr", fr);

        JsonObject items = new JsonObject();
        JsonObject bauble = item(items, "explosion_protect_bauble", "<!i><lang:item.touhou_little_maid.explosion_protect_bauble>");
        JsonObject backpack = item(items, "maid_backpack_small", "<!i>Existing English Backpack");
        JsonObject trumpet = item(items, "trumpet", "<!i>Trumpet");
        JsonObject custom = item(items, "custom", "<!i><#abcdef><lang:custom.key></#abcdef>");
        lore(custom, "<lang:custom.key>", "<!i><lang:en.only.color>", "<!i><red>Custom</red>", "<color:#fedcba>Custom RGB</color>", "<gradient:red:blue>Gradient</gradient>", "§bLegacy lore", "Plain lore", "<i>Explicit italic</i>", "<c:#aabbcc>Alias color</c>", "§x§1§2§a§b§c§dRGB lore", "§l§aColor resets bold", "§a§rReset lore");
        JsonObject raw = item(items, "raw", "<!i>§6Raw Name");
        JsonObject english = item(items, "explosion_protect_bauble_alias", "<!i>English unchanged");
        JsonObject block = item(items, "block_name", "<!i>Block unchanged");
        JsonObject bold = item(items, "bold", "<lang:format.key>");
        JsonObject empty = item(items, "empty_lore", "No lore");
        empty.add("lore", new JsonArray());
        JsonObject camera = item(items, "camera", "<!i>Camera");
        JsonObject advancement = item(items, "kill_100", "<!i>Advancement Icon");
        JsonObject slab = item(items, "smart_slab_init", "<!i>Soul Spell");
        JsonObject missing = new JsonObject();
        missing.addProperty("model", "unchanged:model");
        items.add("touhou_little_maid:no_data", missing);

        CeTextStyles.apply(items, dir);
        eq("<!i><gold><lang:item.touhou_little_maid.explosion_protect_bauble></gold>", bauble.get("item_name").getAsString());
        eq("", bauble.getAsJsonArray("lore").get(0).getAsString());
        eq("<!i><green><lang:tooltips.touhou_little_maid.bauble.desc></green>", bauble.getAsJsonArray("lore").get(1).getAsString());
        eq("<!i><gray><lang:tooltips.touhou_little_maid.bauble.usage></gray>", bauble.getAsJsonArray("lore").get(2).getAsString());
        eq("<!i><gold><lang:tooltips.touhou_little_maid.backpack.desc></gold>", backpack.getAsJsonArray("lore").get(1).getAsString());
        eq("", backpack.getAsJsonArray("lore").get(0).getAsString());
        eq("<!i><gray><lang:tooltips.touhou_little_maid.backpack.usage></gray>", backpack.getAsJsonArray("lore").get(2).getAsString());
        eq("<!i><gray><lang:tooltips.touhou_little_maid.trumpet.desc.usage></gray>", trumpet.getAsJsonArray("lore").get(0).getAsString());
        eq("<!i><dark_red><lang:tooltips.touhou_little_maid.trumpet.desc.note></dark_red>", trumpet.getAsJsonArray("lore").get(1).getAsString());
        eq("<!i><dark_green><lang:tooltips.touhou_little_maid.camera.desc></dark_green>", camera.getAsJsonArray("lore").get(0).getAsString());
        eq("<!i><gray><lang:tooltips.touhou_little_maid.advancement_icon.desc></gray>", advancement.getAsJsonArray("lore").get(0).getAsString());
        eq("<!i><gray><lang:tooltips.touhou_little_maid.smart_slab.maid_name.unknown_line></gray>", slab.getAsJsonArray("lore").get(0).getAsString());
        eq("<!i><gray><lang:tooltips.touhou_little_maid.smart_slab.desc></gray>", slab.getAsJsonArray("lore").get(1).getAsString());
        eq("<!i><#abcdef><lang:custom.key></#abcdef>", custom.get("item_name").getAsString());
        JsonArray styled = custom.getAsJsonArray("lore");
        eq("<!i><aqua><lang:custom.key></aqua>", styled.get(0).getAsString());
        eq("<!i><yellow><lang:en.only.color></yellow>", styled.get(1).getAsString());
        eq("<!i><red>Custom</red>", styled.get(2).getAsString());
        eq("<!i><color:#fedcba>Custom RGB</color>", styled.get(3).getAsString());
        eq("<!i><gradient:red:blue>Gradient</gradient>", styled.get(4).getAsString());
        eq("<!i><aqua>Legacy lore</aqua>", styled.get(5).getAsString());
        eq("<!i><gray>Plain lore</gray>", styled.get(6).getAsString());
        eq("<gray><i>Explicit italic</i></gray>", styled.get(7).getAsString());
        eq("<!i><c:#aabbcc>Alias color</c>", styled.get(8).getAsString());
        eq("<!i><#12abcd>RGB lore</#12abcd>", styled.get(9).getAsString());
        eq("<!i><green>Color resets bold</green>", styled.get(10).getAsString());
        eq("<!i><gray>Reset lore</gray>", styled.get(11).getAsString());
        eq("<!i><gold>Raw Name</gold>", raw.get("item_name").getAsString());
        eq("<!i>English unchanged", english.get("item_name").getAsString());
        eq("<!i><gold>Block unchanged</gold>", block.get("item_name").getAsString());
        eq("<!i><bold><gold><lang:format.key></gold></bold>", bold.get("item_name").getAsString());
        eq("[]", empty.get("lore").toString());
        eq("Existing English Backpack", backpack.get("item_name").getAsString().replace("<!i>", ""));
        JsonObject cleaned = JsonParser.parseString(Files.readString(dir.resolve("fr_fr.json"))).getAsJsonObject();
        eq("texte hex RGB %%s %1$s\nline", cleaned.get("foreign").getAsString());
        eq("Haz click ", cleaned.get("malformed").getAsString());
        eq("Nested", cleaned.getAsJsonObject("nested").get("inside").getAsString());
        eq("Array", cleaned.getAsJsonArray("array").get(0).getAsString());
        for (String locale : new String[]{"zh_cn", "en_us", "fr_fr"}) {
            String json = Files.readString(dir.resolve(locale + ".json"));
            if (json.contains("§") || json.contains("<lang:") || json.contains("<gold>")) throw new AssertionError("Styled translation: " + locale);
            checks++;
        }
        JsonObject firstItems = items.deepCopy();
        Map<Path, String> firstFiles = new LinkedHashMap<>();
        try (var paths = Files.list(dir)) {
            for (Path path : paths.filter(Files::isRegularFile).toList()) firstFiles.put(path, Files.readString(path));
        }
        CeTextStyles.apply(items, dir);
        eq(firstItems.toString(), items.toString());
        for (Map.Entry<Path, String> file : firstFiles.entrySet()) eq(file.getValue(), Files.readString(file.getKey()));
        Path missingDir = dir.resolve("absent");
        JsonObject noLang = new JsonObject();
        JsonObject data = item(noLang, "plain", "§6Untranslated");
        lore(data, "Plain");
        CeTextStyles.apply(noLang, missingDir);
        eq("<!i><gold>Untranslated</gold>", data.get("item_name").getAsString());
        eq("<!i><gray>Plain</gray>", data.getAsJsonArray("lore").get(0).getAsString());
        Path rawDir = dir.resolve("raw-names");
        Files.createDirectories(rawDir);
        write(rawDir, "en_us", en);
        JsonObject rawNames = new JsonObject();
        JsonObject rawBauble = item(rawNames, "explosion_protect_bauble", "<!i>English from gen.itemName");
        CeTextStyles.apply(rawNames, rawDir);
        eq("<!i><gold>English from gen.itemName</gold>", rawBauble.get("item_name").getAsString());
        System.out.println("CeTextStylesTest PASS: " + checks + " assertions; 0 skipped");
    }

    private static void put(JsonObject object, String key, String value) {
        object.addProperty(key, value);
    }

    private static void write(Path dir, String locale, JsonObject object) throws Exception {
        Files.writeString(dir.resolve(locale + ".json"), new Gson().toJson(object));
    }

    private static JsonObject item(JsonObject items, String id, String name) {
        JsonObject data = new JsonObject();
        data.addProperty("item_name", name);
        JsonObject item = new JsonObject();
        item.add("data", data);
        items.add("touhou_little_maid:" + id, item);
        return data;
    }

    private static void lore(JsonObject data, String... lines) {
        JsonArray lore = new JsonArray();
        for (String line : lines) lore.add(line);
        data.add("lore", lore);
    }

    private static void eq(String expected, String actual) {
        if (!expected.equals(actual)) throw new AssertionError("Expected " + expected + " but got " + actual);
        checks++;
    }
}
