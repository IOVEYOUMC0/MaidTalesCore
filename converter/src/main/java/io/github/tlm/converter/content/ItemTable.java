package io.github.tlm.converter.content;

import com.google.gson.JsonArray;
import com.google.gson.JsonObject;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.stream.Stream;

/**
 * 普通物品表：原模组 {@code items/*.json} 中不属于家具的全部物品。
 *
 * <p>堆叠、耐久、稀有度取自原模组各 Item 类的 {@code Properties}（stacksTo / durability / rarity），
 * 以原版数据组件写出，交互逻辑由插件后续实现。
 */
final class ItemTable {

    /** 耐久：ItemCamera、ItemChisel、ItemExtinguisher、ItemGohei 与 InitItems 里的 ItemDamageableBauble。 */
    private static final Map<String, Integer> DURABILITY = Map.ofEntries(
            Map.entry("camera", 50),
            Map.entry("chisel", 64),
            Map.entry("extinguisher", 128),
            Map.entry("hakurei_gohei", 1200),
            Map.entry("sanae_gohei", 1200),
            Map.entry("explosion_protect_bauble", 32),
            Map.entry("fire_protect_bauble", 128),
            Map.entry("projectile_protect_bauble", 64),
            Map.entry("magic_protect_bauble", 128),
            Map.entry("fall_protect_bauble", 32),
            Map.entry("drown_protect_bauble", 64),
            Map.entry("ultramarine_orb_elixir", 6),
            Map.entry("nimble_fabric", 64));

    /** stacksTo(1) 的物品（不含已带耐久的，耐久物品原版强制不可堆叠）。 */
    private static final Set<String> SINGLE = Set.of(
            "broom", "chair", "chair_show", "entity_id_copy", "favorability_tool_add", "favorability_tool_reduce",
            "favorability_tool_full", "film", "red_fox_scroll", "white_fox_scroll", "garage_kit", "kappa_compass",
            "maid_backpack_small", "maid_backpack_middle", "maid_backpack_big", "maid_beacon",
            "crafting_table_backpack", "ender_chest_backpack", "furnace_backpack", "tank_backpack", "maid_bed",
            "pink_maid_bed", "white_maid_bed", "black_maid_bed", "yellow_maid_bed", "blue_maid_bed",
            "green_maid_bed", "purple_maid_bed", "model_switcher", "item_magnet_bauble", "mute_bauble", "photo",
            "owner_conversion_tool", "picnic_basket", "servant_bell", "smart_slab_init", "smart_slab_empty",
            "smart_slab_has_maid", "substitute_jizo", "trumpet", "wireless_io",
            // ItemAdvancementIcon
            "change_chair_model", "change_maid_model", "maid_100_healthy", "kill_100", "kill_slime_300",
            "all_netherite_equipment", "kill_wither", "kill_dragon", "tacz_gun_icon");

    /**
     * 公开物品到 CE 分类的映射；家具物品由 FurnitureTable 归类。
     * 未列出的资源/内部物品不会进入创造菜单。
     */
    private static final Map<String, Set<String>> CATEGORY_ITEMS = Map.of(
            "maid", Set.of(
                    "maid_spawn_egg", "fairy_spawn_egg", "hakurei_gohei", "sanae_gohei", "power_point", "power_point_orb",
                    "smart_slab_empty", "smart_slab_init", "smart_slab_has_maid", "maid_backpack_small",
                    "maid_backpack_middle", "maid_backpack_big", "crafting_table_backpack", "ender_chest_backpack",
                    "furnace_backpack", "tank_backpack", "film", "extinguisher", "substitute_jizo"),
            "bauble", Set.of(
                    "ultramarine_orb_elixir", "explosion_protect_bauble", "fire_protect_bauble",
                    "projectile_protect_bauble", "magic_protect_bauble", "fall_protect_bauble",
                    "drown_protect_bauble", "nimble_fabric", "item_magnet_bauble", "mute_bauble", "wireless_io"),
            "model", Set.of(
                    "camera", "photo", "chisel", "garage_kit", "model_switcher", "chair_show",
                    "change_maid_model", "change_chair_model"),
            "admin", Set.of(
                    "favorability_tool_add", "favorability_tool_reduce", "favorability_tool_full",
                    "owner_conversion_tool", "entity_id_copy", "monster_list",
                    "maid_100_healthy", "kill_100", "kill_slime_300", "kill_wither", "kill_dragon",
                    "all_netherite_equipment", "tacz_gun_icon"),
            "misc", Set.of(
                    "broom", "trumpet", "red_fox_scroll", "white_fox_scroll", "servant_bell", "kappa_compass",
                    "maid_beacon", "snack_cabinet", "shrine", "scarecrow"));

    private static final Set<String> EXTRA_CATEGORY_ITEMS = Set.of(
            "crafting_table_backpack", "ender_chest_backpack", "furnace_backpack", "tank_backpack");

    /** 原模组有贴图/物品模型、但没有 items/<id>.json 定义的特殊物品。 */
    private static final Set<String> EXTRA_ITEMS = Set.of(
            "crafting_table_backpack", "ender_chest_backpack", "furnace_backpack", "tank_backpack",
            "power_point_orb");

    private static final Map<String, String> RARITY = Map.of(
            "favorability_tool_add", "epic",
            "favorability_tool_reduce", "epic",
            "favorability_tool_full", "epic",
            "owner_conversion_tool", "epic",
            "substitute_jizo", "epic",
            "smart_slab_init", "rare",
            "smart_slab_empty", "rare",
            "smart_slab_has_maid", "rare");

    private ItemTable() {
    }

    static void generateItems(ContentPackGenerator gen, JsonObject out) throws IOException {
        Path dir = gen.assets().resolve("items");
        try (Stream<Path> files = Files.list(dir)) {
            for (Path file : files.sorted().toList()) {
                String id = file.getFileName().toString().replace(".json", "");
                if (FurnitureTable.isFurniture(id)) {
                    continue;
                }
                out.add(ContentPackGenerator.id(id), item(gen, id));
                String category = categoryOf(id);
                if (category != null) {
                    gen.addCategoryItem(category, id);
                }
            }
        }
        for (String id : EXTRA_ITEMS) {
            if (!out.has(ContentPackGenerator.id(id))) {
                out.add(ContentPackGenerator.id(id), item(gen, id));
                gen.addCategoryItem("maid", id);
            }
        }
    }

    /** 单个物品定义；家具表也复用它来写物品本体部分。 */
    static JsonObject item(ContentPackGenerator gen, String id) throws IOException {
        JsonObject components = new JsonObject();
        Integer durability = DURABILITY.get(id);
        if (durability != null) {
            components.addProperty("minecraft:max_damage", durability);
            components.addProperty("minecraft:damage", 0);
            components.addProperty("minecraft:max_stack_size", 1);
        } else if (SINGLE.contains(id)) {
            components.addProperty("minecraft:max_stack_size", 1);
        }
        String rarity = RARITY.get(id);
        if (rarity != null) {
            components.addProperty("minecraft:rarity", rarity);
        }
        if ("power_point".equals(id)) {
            // 用雪球作为底层材质即可直接右键投掷；外观仍由 CE 物品模型决定。
            components.addProperty("minecraft:max_stack_size", 64);
        }

        JsonObject data = new JsonObject();
        data.addProperty("item_name", gen.itemName(id));
        if (!components.isEmpty()) {
            data.add("components", components);
        }

        JsonObject item = new JsonObject();
        if ("power_point".equals(id) || "power_point_orb".equals(id)) {
            item.addProperty("material", "snowball");
        }
        item.add("data", data);
        switch (id) {
            case "hakurei_gohei", "sanae_gohei" -> addMainHandEquipment(item, data, 4, -2);
            case "maid_beacon" -> addMainHandEquipment(item, data, 3, -3.2);
            default -> {
            }
        }
        item.add("model", gen.itemModel(id));
        com.google.gson.JsonArray tags = itemTags(id);
        if (!tags.isEmpty()) {
            JsonObject settings = new JsonObject();
            settings.add("tags", tags);
            item.add("settings", settings);
        }
        return item;
    }

    private static void addMainHandEquipment(JsonObject item, JsonObject data, double damage, double speed) {
        JsonArray attributes = new JsonArray();
        attributes.add(mainHandModifier("attack_damage", damage));
        attributes.add(mainHandModifier("attack_speed", speed));
        data.add("attribute_modifiers", attributes);

        JsonArray hidden = new JsonArray();
        hidden.add("attribute_modifiers");
        data.add("hide_tooltip", hidden);

        // 主手说明按标准玩家的基础伤害 1 和基础攻速 4 显示总值。
        JsonArray lore = new JsonArray();
        lore.add("");
        lore.add("<!i><gray><lang:item.modifiers.mainhand></gray>");
        lore.add(String.format(Locale.ROOT, "<!i><dark_green>  %.1f <lang:attribute.name.attack_damage></dark_green>",
                1 + damage));
        lore.add(String.format(Locale.ROOT, "<!i><dark_green>  %.1f <lang:attribute.name.attack_speed></dark_green>",
                4 + speed));
        data.add("lore", lore);

        JsonObject attributesUpdate = new JsonObject();
        attributesUpdate.add("attribute_modifiers", attributes.deepCopy());
        JsonObject insertLore = new JsonObject();
        insertLore.addProperty("position", "TAIL");
        insertLore.add("lore", lore.deepCopy());
        JsonObject tooltipUpdate = new JsonObject();
        tooltipUpdate.add("hide_tooltip", hidden.deepCopy());
        tooltipUpdate.add("insert_lore", insertLore);

        JsonObject updater = new JsonObject();
        updater.add("1", applyDataUpdate(attributesUpdate));
        updater.add("2", applyDataUpdate(tooltipUpdate));
        item.add("updater", updater);
    }

    private static JsonObject applyDataUpdate(JsonObject data) {
        JsonObject update = new JsonObject();
        update.addProperty("type", "apply_data");
        update.add("data", data);
        return update;
    }

    private static JsonObject mainHandModifier(String attribute, double amount) {
        JsonObject modifier = new JsonObject();
        modifier.addProperty("type", "minecraft:" + attribute);
        modifier.addProperty("id", "minecraft:base_" + attribute);
        modifier.addProperty("slot", "mainhand");
        modifier.addProperty("amount", amount);
        modifier.addProperty("operation", "add_value");
        return modifier;
    }

    /** 物品分类标签：背包容量/特殊背包、床，供 A 读取 CE tags，不再靠 id 列表识别。 */
    private static com.google.gson.JsonArray itemTags(String id) {
        com.google.gson.JsonArray tags = new com.google.gson.JsonArray();
        switch (id) {
            case "maid_backpack_small" -> tags.add(ContentPackGenerator.id("backpack_small"));
            case "maid_backpack_middle" -> tags.add(ContentPackGenerator.id("backpack_middle"));
            case "maid_backpack_big" -> tags.add(ContentPackGenerator.id("backpack_big"));
            case "crafting_table_backpack" -> tags.add(ContentPackGenerator.id("backpack_crafting_table"));
            case "ender_chest_backpack" -> tags.add(ContentPackGenerator.id("backpack_ender_chest"));
            case "furnace_backpack" -> tags.add(ContentPackGenerator.id("backpack_furnace"));
            case "tank_backpack" -> tags.add(ContentPackGenerator.id("backpack_tank"));
            default -> {
            }
        }
        if (!tags.isEmpty()) {
            tags.add(ContentPackGenerator.id("backpack"));
        }
        if ("maid_bed".equals(id) || id.endsWith("_maid_bed")) {
            // 床染色配方与识别都使用 maid_bed 标签
            tags.add(ContentPackGenerator.id("maid_bed"));
        }
        return tags;
    }

    private static String categoryOf(String id) {
        for (Map.Entry<String, Set<String>> entry : CATEGORY_ITEMS.entrySet()) {
            if (entry.getValue().contains(id)) {
                return entry.getKey();
            }
        }
        return null;
    }
}
