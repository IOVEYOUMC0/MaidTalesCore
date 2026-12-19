package io.github.tlm.converter.content;

import com.google.gson.Gson;
import com.google.gson.GsonBuilder;
import com.google.gson.JsonArray;
import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import com.google.gson.JsonPrimitive;

import java.io.IOException;
import java.io.Reader;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.TreeMap;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import java.util.stream.Stream;

/** Keeps resource-pack translations plain and applies their styles to CE text components. */
public final class CeTextStyles {
    private static final String NS = "touhou_little_maid";
    private static final String TIP = "tooltips." + NS + ".";
    private static final String MSG = "message." + NS + ".";
    private static final String GUI = "gui." + NS + ".";
    /**
     * 模组 {@code ItemWirelessIO.TOOLTIPS_PREFIX}：绿色竖块 + 一个空格，后接灰色的状态文本。
     * 模组把它写在代码里，语言文件没有对应键；这里照抄成 MiniMessage 前缀。
     */
    private static final String STATUS_PREFIX = "<green>\u258D </green>";
    private static final Gson GSON = new GsonBuilder().disableHtmlEscaping().setPrettyPrinting().create();
    private static final Pattern LEGACY = Pattern.compile("(?i)§x(?:§[0-9a-f]){6}|§#[0-9a-f]{6}|§[0-9a-fk-orx]");
    private static final Pattern LANG = Pattern.compile("<lang:([^:>]+)(?::[^>]*)?>", Pattern.CASE_INSENSITIVE);
    /** 九种进度图标：模组用 {@code overrideDescription} 共用 {@code item...advancement_icon} 与同一条说明。 */
    private static final List<String> ADVANCEMENT_ICONS = List.of(
            "change_chair_model", "change_maid_model", "maid_100_healthy", "kill_100", "kill_slime_300",
            "all_netherite_equipment", "kill_wither", "kill_dragon", "tacz_gun_icon");
    private static final Pattern COLOR = Pattern.compile("(?i)<(?:#[0-9a-f]{6}|black|dark_blue|dark_green|dark_aqua|dark_red|dark_purple|gold|gr[ae]y|dark_gr[ae]y|blue|green|aqua|red|light_purple|yellow|white|(?:c|colou?r):[^>]+|gradient:[^>]+|rainbow(?::[^>]+)?|transition:[^>]+|pride(?::[^>]+)?)>");
    private static final Pattern ITALIC = Pattern.compile("(?i)<(?:!?i|!?italic)(?::(?:true|false))?>");
    private static final String[] COLORS = {"black", "dark_blue", "dark_green", "dark_aqua", "dark_red", "dark_purple", "gold", "gray", "dark_gray", "blue", "green", "aqua", "red", "light_purple", "yellow", "white"};
    private static final Map<Character, String> DECORATIONS = Map.of('k', "obfuscated", 'l', "bold", 'm', "strikethrough", 'n', "underlined", 'o', "italic");

    private CeTextStyles() {
    }

    /** Reads styles before removing legacy codes from every copied locale; existing CE colors win. */
    public static void apply(JsonObject items, Path resourcepackLangDir) throws IOException {
        Map<Path, JsonObject> files = new LinkedHashMap<>();
        if (Files.isDirectory(resourcepackLangDir)) {
            try (Stream<Path> paths = Files.list(resourcepackLangDir)) {
                for (Path path : paths.filter(Files::isRegularFile)
                        .filter(p -> p.getFileName().toString().endsWith(".json")).sorted().toList()) {
                    try (Reader reader = Files.newBufferedReader(path, StandardCharsets.UTF_8)) {
                        files.put(path, JsonParser.parseReader(reader).getAsJsonObject());
                    }
                }
            }
        }
        Map<String, String> translations = new LinkedHashMap<>();
        Map<String, Style> styles = new LinkedHashMap<>();
        // One component style must be shared by all locales; prefer Chinese, then English explicit styles.
        for (String locale : List.of("zh_cn.json", "en_us.json")) {
            for (Map.Entry<Path, JsonObject> file : files.entrySet()) {
                if (!file.getKey().getFileName().toString().equals(locale)) continue;
                for (Map.Entry<String, JsonElement> entry : file.getValue().entrySet()) {
                    if (!isString(entry.getValue())) continue;
                    String raw = entry.getValue().getAsString();
                    translations.putIfAbsent(entry.getKey(), raw);
                    Style style = legacyStyle(raw);
                    Style previous = styles.get(entry.getKey());
                    if (previous == null || previous.color() == null && style.color() != null) {
                        styles.put(entry.getKey(), style);
                    }
                }
            }
        }
        for (Map.Entry<String, JsonElement> entry : items.entrySet()) {
            if (!entry.getValue().isJsonObject()) continue;
            JsonObject item = entry.getValue().getAsJsonObject();
            if (!item.has("data") || !item.get("data").isJsonObject()) continue;
            JsonObject data = item.getAsJsonObject("data");
            String shortId = entry.getKey().substring(entry.getKey().indexOf(':') + 1);
            String nameKey = "item." + NS + "." + shortId;
            if (!translations.containsKey(nameKey)) nameKey = "block." + NS + "." + shortId;
            if (isString(data.get("item_name"))) {
                data.addProperty("item_name", styleText(data.get("item_name").getAsString(), false, styles, nameKey));
            }
            if (!data.has("lore")) {
                JsonArray lore = new JsonArray();
                for (String line : loreKeys(shortId)) {
                    String key = langKey(line);
                    // 空行是提示块的分隔行，没有键可查；其余行要求译文真实存在。
                    if (key == null || translations.containsKey(key)) {
                        lore.add(line);
                    }
                }
                if (!lore.isEmpty()) data.add("lore", lore);
            }
            if (data.has("lore") && data.get("lore").isJsonArray()) {
                JsonArray lore = data.getAsJsonArray("lore");
                for (int i = 0; i < lore.size(); i++) {
                    if (isString(lore.get(i))) {
                        lore.set(i, new JsonPrimitive(styleText(lore.get(i).getAsString(), true, styles, null)));
                    }
                }
            }
        }
        for (Map.Entry<Path, JsonObject> file : files.entrySet()) {
            if (clean(file.getValue())) {
                JsonObject sorted = new JsonObject();
                new TreeMap<>(file.getValue().asMap()).forEach(sorted::add);
                Files.writeString(file.getKey(), GSON.toJson(sorted) + "\n", StandardCharsets.UTF_8);
            }
        }
    }

    private static String stripLegacy(String raw) {
        return LEGACY.matcher(raw).replaceAll("").replace("§", "");
    }

    private static boolean isString(JsonElement value) {
        return value != null && value.isJsonPrimitive() && value.getAsJsonPrimitive().isString();
    }

    private static boolean clean(JsonElement value) {
        boolean changed = false;
        if (value.isJsonObject()) {
            for (Map.Entry<String, JsonElement> entry : value.getAsJsonObject().entrySet()) {
                if (isString(entry.getValue())) {
                    String raw = entry.getValue().getAsString();
                    String plain = stripLegacy(raw);
                    if (!raw.equals(plain)) {
                        entry.setValue(new JsonPrimitive(plain));
                        changed = true;
                    }
                } else {
                    changed |= clean(entry.getValue());
                }
            }
        } else if (value.isJsonArray()) {
            JsonArray array = value.getAsJsonArray();
            for (int i = 0; i < array.size(); i++) {
                if (isString(array.get(i))) {
                    String raw = array.get(i).getAsString();
                    String plain = stripLegacy(raw);
                    if (!raw.equals(plain)) {
                        array.set(i, new JsonPrimitive(plain));
                        changed = true;
                    }
                } else {
                    changed |= clean(array.get(i));
                }
            }
        }
        return changed;
    }

    private static String styleText(String raw, boolean lore, Map<String, Style> styles, String nameKey) {
        String plain = stripLegacy(raw);
        // 空行是提示块的分隔行：保持空串，补上灰色/斜体标记会变成一行可见内容。
        if (plain.isEmpty()) {
            return "";
        }
        Style style = legacyStyle(raw);
        if (style.color() == null && style.decorations().isEmpty()) {
            Matcher key = LANG.matcher(raw);
            style = styles.getOrDefault(key.find() ? key.group(1) : nameKey, Style.EMPTY);
        }
        String text = plain;
        boolean nonitalic = text.startsWith("<!i>");
        if (nonitalic) text = text.substring("<!i>".length());
        String color = COLOR.matcher(text).find() ? null : style.color();
        if (color == null && lore && !COLOR.matcher(text).find()) color = "gray";
        if (color != null) text = "<" + color + ">" + text + "</" + color + ">";
        for (String decoration : style.decorations()) {
            if (!text.toLowerCase(Locale.ROOT).contains("<" + decoration + ">")
                    && !(decoration.equals("italic") && (nonitalic || ITALIC.matcher(text).find()))) {
                text = "<" + decoration + ">" + text + "</" + decoration + ">";
            }
        }
        return ITALIC.matcher(text).find() ? text : "<!i>" + text;
    }

    private static Style legacyStyle(String raw) {
        String color = null;
        List<String> decorations = new ArrayList<>();
        Matcher matcher = LEGACY.matcher(raw);
        while (matcher.find()) {
            String code = matcher.group().toLowerCase(Locale.ROOT);
            if (code.startsWith("§x") && code.length() == 14) {
                color = "#" + code.substring(2).replace("§", "");
                decorations.clear();
            } else if (code.startsWith("§#")) {
                color = code.substring(1);
                decorations.clear();
            } else {
                int index = "0123456789abcdef".indexOf(code.charAt(1));
                if (index >= 0) {
                    color = COLORS[index];
                    decorations.clear();
                } else if (code.charAt(1) == 'r') {
                    color = null;
                    decorations.clear();
                } else if (DECORATIONS.containsKey(code.charAt(1))) {
                    String decoration = DECORATIONS.get(code.charAt(1));
                    if (!decorations.contains(decoration)) decorations.add(decoration);
                }
            }
            // A translation component cannot carry separate styles for its interior text segments.
            if (matcher.end() < raw.length() && raw.charAt(matcher.end()) != '§') break;
        }
        return new Style(color, decorations);
    }

    /**
     * 物品提示行的语言键（按模组实际渲染顺序）。
     *
     * <p>顺序与模组一致：物品自身 {@code appendHoverText} 的行在前，客户端 {@code AddInformationEvent}
     * 追加的饰品/背包行在后；该事件在提示块前先塞一行空格，这里用空串表达（渲染为一行空行）。
     * 依赖物品组件（NBT）的行无法静态表达：仆人铃 UUID、狐狸卷轴追踪维度/坐标、女仆信标 P 点数值
     * 不做；隙间（{@code wireless_io}）只写默认占位行（输出 / 白名单 / 未绑定），
     * 插件侧在绑定、解绑、切换模式/过滤、打开界面后按同一顺序整块重建 lore。
     */
    private static List<String> loreKeys(String id) {
        List<String> keys = new ArrayList<>(ownLoreKeys(id));
        if (isBackpack(id)) {
            keys.add("");
            keys.add(tag(TIP + "backpack.desc"));
            keys.add(tag(TIP + "backpack.usage"));
        } else if (isBauble(id)) {
            keys.add("");
            keys.add(tag(TIP + "bauble.desc"));
            keys.add(tag(TIP + "bauble.usage"));
        }
        return keys;
    }

    /** 物品自身 {@code appendHoverText} 的静态行；颜色取模组代码里的 {@code withStyle}。 */
    private static List<String> ownLoreKeys(String id) {
        return switch (id) {
            // 模组码：ChatFormatting.DARK_GREEN；语言文件里没有颜色码。
            case "camera" -> List.of(colored(TIP + "camera.desc", "dark_green"));
            // 模组码：usage 为 GRAY，note 为 DARK_RED（语言文件是 §c，比代码浅）。
            case "trumpet" -> List.of(tag(TIP + "trumpet.desc.usage"), colored(TIP + "trumpet.desc.note", "dark_red"));
            // 模组先输出状态三行（io 模式/过滤模式/绑定坐标），再空行、两条用法；
            // 三行随物品 custom_data 变化，静态配置只表达“默认组件值”（输出、白名单、未绑定）：
            // 插件在状态变化后按同一顺序整块重建 lore，这里保留默认占位行供新物品首次显示。
            case "wireless_io" -> List.of(
                    status(TIP + "wireless_io.io_mode.output"),
                    status(TIP + "wireless_io.filter_mode.whitelist"),
                    status(TIP + "wireless_io.binding_pos.none"),
                    "",
                    tag(TIP + "wireless_io.usage.1"),
                    tag(TIP + "wireless_io.usage.2"));
            // 河童罗盘：四条用法来自 message.* 键，模组不加 withStyle，语言文件自带 §6/§b。
            case "kappa_compass" -> List.of(
                    tag(MSG + "kappa_compass.usage.set_pos"),
                    tag(MSG + "kappa_compass.usage.clear_pos"),
                    tag(MSG + "kappa_compass.usage.write_pos_to_maid"),
                    tag(MSG + "kappa_compass.usage.clear_maid_pos"));
            // 空照片/胶片：模组在物品没有女仆数据时输出 DARK_RED 提示，物品定义即该状态。
            case "photo" -> List.of(colored(TIP + "photo.no_data.desc", "dark_red"));
            case "film" -> List.of(colored(TIP + "film.no_data.desc", "dark_red"));
            // 未绑定的模型切换器：模组走 gui.* 键 + DARK_RED。
            case "model_switcher" -> List.of(colored(GUI + "model_switcher.uuid.empty", "dark_red"));
            // 零食柜：模组用方块键 block.*.tip（ItemSnackCabinet）。
            case "snack_cabinet" -> List.of(tag("block." + NS + ".snack_cabinet.tip"));
            // INIT 变体额外输出“女仆名称：未知”，排在 desc 之前；其余两态只有 desc。
            case "smart_slab_init" -> List.of(tag(TIP + "smart_slab.maid_name.unknown_line"), tag(TIP + "smart_slab.desc"));
            case "smart_slab_empty", "smart_slab_has_maid" -> List.of(tag(TIP + "smart_slab.desc"));
            case "chair_show" -> List.of(tag(TIP + "chair_show.desc"));
            case "broom" -> List.of(tag(TIP + "broom.desc"));
            case "entity_id_copy" -> List.of(tag(TIP + "entity_id_copy.desc"));
            case "favorability_tool_add", "favorability_tool_reduce", "favorability_tool_full" ->
                    List.of(tag(TIP + "favorability_tool." + id.substring("favorability_tool_".length())));
            case "red_fox_scroll" -> List.of(tag(TIP + "fox_scroll.red"));
            case "white_fox_scroll" -> List.of(tag(TIP + "fox_scroll.white"));
            case "servant_bell" -> List.of(tag(TIP + "servant_bell.desc.1"), tag(TIP + "servant_bell.desc.2"));
            case "substitute_jizo" -> List.of(tag(TIP + "substitute_jizo.desc"));
            // 模组把配置里的生成半径当参数，静态定义取默认值 48（见 item-text-extra.json）。
            case "scarecrow" -> List.of(tag(TIP + "scarecrow.desc.default_range"));
            case "chair", "cushion", "long_stool", "tall_stool", "low_stool", "park_bench", "square_table",
                 "kotatsu", "class_chair" ->
                    List.of(tag(TIP + "chair.place.desc"), tag(TIP + "chair.destroy.desc"), tag(TIP + "chair.gui.desc"));
            default -> ADVANCEMENT_ICONS.contains(id) ? List.of(tag(TIP + "advancement_icon.desc")) : List.of();
        };
    }

    /** 饰品：模组用 {@code BaubleManager} 判定，客户端事件据此追加 desc/usage。 */
    private static boolean isBauble(String id) {
        return id.matches(".*(_protect_bauble|nimble_fabric|item_magnet_bauble|mute_bauble|ultramarine_orb_elixir|wireless_io)$");
    }

    /** 背包：模组用 {@code BackpackManager} 判定，客户端事件据此追加 desc/usage。 */
    private static boolean isBackpack(String id) {
        return id.startsWith("maid_backpack_") || id.endsWith("_backpack") || id.equals("next_update_model_backpack");
    }

    /** 不带颜色的提示行：译文由客户端语言文件解析。 */
    private static String tag(String key) {
        return "<lang:" + key + ">";
    }

    /** 带明确颜色的提示行：语言文件给文本，颜色来自模组代码，二者都不在 yml 里重复。 */
    private static String colored(String key, String color) {
        return "<" + color + ">" + tag(key) + "</" + color + ">";
    }

    /** 模组 {@code ItemWirelessIO} 的状态行：绿色竖块前缀 + 灰色标签。 */
    private static String status(String key) {
        return STATUS_PREFIX + "<gray>" + tag(key) + "</gray>";
    }

    /** 从提示行里取出第一个 {@code <lang:...>} 键；空行返回 null。 */
    private static String langKey(String line) {
        Matcher matcher = LANG.matcher(line);
        return matcher.find() ? matcher.group(1) : null;
    }

    private record Style(String color, List<String> decorations) {
        private static final Style EMPTY = new Style(null, List.of());
    }
}
