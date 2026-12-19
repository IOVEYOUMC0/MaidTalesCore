package io.github.tlm.converter.content;

import com.google.gson.JsonArray;
import com.google.gson.JsonObject;

final class MaidBedTable {
    private static final String CARRIER = "minecraft:soul_campfire[facing=south,lit=false,signal_fire=true,waterlogged=false]";
    private static final String BLOCK_BEHAVIOR = "touhou_little_maid:maid_bed";
    static final String ITEM_BEHAVIOR = "touhou_little_maid:maid_bed_item";

    private MaidBedTable() {
    }

    static JsonObject carrierMapping() {
        JsonObject mapping = new JsonObject();
        mapping.addProperty(CARRIER, "minecraft:soul_campfire[facing=south,lit=false,signal_fire=false,waterlogged=false]");
        return mapping;
    }

    static void convert(JsonObject items, JsonObject blocks, JsonObject legacyFurniture) {
        for (String color : new String[]{"pink", "white", "black", "yellow", "blue", "green", "purple"}) {
            String path = color + "_maid_bed";
            String id = ContentPackGenerator.id(path);
            JsonObject item = items.getAsJsonObject(id);
            if (item == null) {
                continue;
            }
            legacyFurniture.add(id, item.getAsJsonObject("behavior").getAsJsonObject("furniture"));
            JsonObject placement = new JsonObject();
            placement.addProperty("type", ITEM_BEHAVIOR);
            item.add("behavior", placement);
            blocks.add(id, block(path, color.equals("pink") || color.equals("blue") ? 1 : 2));
        }
    }

    private static JsonObject block(String path, int modelOffset) {
        JsonObject block = new JsonObject();
        JsonObject settings = new JsonObject();
        settings.addProperty("hardness", 0.2);
        settings.addProperty("resistance", 0.2);
        settings.addProperty("is_suffocating", false);
        settings.addProperty("is_redstone_conductor", false);
        settings.addProperty("push_reaction", "block");
        settings.addProperty("support_shape", "cobweb");
        block.add("settings", settings);
        JsonObject loot = new JsonObject();
        loot.addProperty("template", "default:loot_table/self");
        block.add("loot", loot);
        JsonObject behavior = new JsonObject();
        behavior.addProperty("type", BLOCK_BEHAVIOR);
        block.add("behavior", behavior);
        JsonObject culling = new JsonObject();
        culling.addProperty("aabb_expansion", 1.5);
        block.add("entity_culling", culling);

        JsonObject states = new JsonObject();
        JsonObject properties = new JsonObject();
        properties.add("facing", type("horizontal_direction"));
        JsonObject parts = type("string");
        JsonArray values = new JsonArray();
        values.add("foot");
        values.add("head");
        parts.add("values", values);
        properties.add("part", parts);
        states.add("properties", properties);

        JsonObject appearances = new JsonObject();
        appearances.add("foot", appearance());
        JsonObject variants = new JsonObject();
        variants.add("part=foot", namedAppearance("foot"));
        addHead(appearances, variants, path, "north", 0, 0.5, 0.5 + modelOffset);
        addHead(appearances, variants, path, "east", 90, 0.5 - modelOffset, 0.5);
        addHead(appearances, variants, path, "south", 180, 0.5, 0.5 - modelOffset);
        addHead(appearances, variants, path, "west", 270, 0.5 + modelOffset, 0.5);
        states.add("appearances", appearances);
        states.add("variants", variants);
        block.add("states", states);
        return block;
    }

    private static void addHead(JsonObject appearances, JsonObject variants, String path,
                                String facing, int yaw, double x, double z) {
        JsonObject renderer = type("better_model");
        renderer.addProperty("model", "tlm_block_" + path);
        renderer.addProperty("position", x + ",0," + z);
        renderer.addProperty("yaw", yaw);
        JsonArray renderers = new JsonArray();
        renderers.add(renderer);
        JsonObject appearance = appearance();
        appearance.add("entity_renderer", renderers);
        appearances.add(facing, appearance);
        variants.add("facing=" + facing + ",part=head", namedAppearance(facing));
    }

    private static JsonObject appearance() {
        JsonObject appearance = new JsonObject();
        appearance.addProperty("state", CARRIER);
        appearance.addProperty("transparent", true);
        return appearance;
    }

    private static JsonObject type(String name) {
        JsonObject object = new JsonObject();
        object.addProperty("type", name);
        return object;
    }

    private static JsonObject namedAppearance(String name) {
        JsonObject object = new JsonObject();
        object.addProperty("appearance", name);
        return object;
    }
}
