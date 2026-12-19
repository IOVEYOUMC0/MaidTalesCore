package io.github.tlm.converter.content;

import com.google.gson.Gson;
import com.google.gson.GsonBuilder;
import com.google.gson.JsonArray;
import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import io.github.tlm.converter.bedrock.BedrockGeometry;
import io.github.tlm.converter.convert.BbModelWriter;

import java.io.File;
import java.io.IOException;
import java.io.InputStream;
import java.io.InputStreamReader;
import java.io.Reader;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.TreeMap;
import java.util.stream.Stream;

/**
 * 从原模组资源生成 CraftEngine 内容包（阶段 2：物品、可放置方块、语言、配方）。
 *
 * <p>输出两部分：
 * <ul>
 *   <li>{@code <out>/content/}：CE 内容包，插件释放到 {@code CraftEngine/resources/touhou_little_maid/}；</li>
 *   <li>{@code <out>/models/}：方块/实体的 Bedrock 模型转出的 .bbmodel，释放到 BetterModel。</li>
 * </ul>
 *
 * <p>CE 配置写为展开的 YAML；模型、语言与运行时数据保留 JSON 格式。
 *
 * <p>本阶段只解决「能拿到、能看到、能放下、能合成」；物品与方块的交互逻辑在后续阶段由插件实现。
 */
public final class ContentPackGenerator {

    /** tlm_models.json（由 ModelPackConverter 产出）；椅子家具需要读里面的坐高。 */
    static Path MANIFEST;

    /**
     * 当前正在生成的内容包的 assets 根目录（原模组的 {@code assets/touhou_little_maid}）。
     *
     * <p>棋子的立体烘焙要回头读原模型（{@code models/bedrock/block/cchess_pieces.json}），
     * 而那条路径只有这里知道，所以留一个静态出口。
     */
    private static Path CURRENT_ASSETS;

    static Path assetsRoot() {
        return CURRENT_ASSETS;
    }

    static final String NS = "touhou_little_maid";

    private static final Gson GSON = new GsonBuilder().disableHtmlEscaping().setPrettyPrinting().create();
    /** 1.20 遗留、26.1 已移除的物品：连定义一起移除，避免 /give 和 CE 菜单混入旧物。 */
    private static final java.util.Set<String> REMOVED_IDS = java.util.Set.of(
            "crafting_table_backpack", "ender_chest_backpack", "furnace_backpack", "tank_backpack",
            "maid_bed", "monster_list",
            // 原模组调试/占位物品：插件没有对应玩法，也没有配方或战利品引用。
            "entity_placeholder", "spawn_lightning_bolt");

    /** 原模组 26.x 资源里缺失的部分物品翻译：转换器补到资源包 en_us / zh_cn。 */
    private static final Map<String, String[]> FALLBACK_NAMES = Map.of(
            "ender_chest_backpack", new String[]{"Ender Chest Backpack", "末影箱背包"},
            "crafting_table_backpack", new String[]{"Crafting Table Backpack", "工作台背包"},
            "tank_backpack", new String[]{"Tank Backpack", "储罐背包"},
            "furnace_backpack", new String[]{"Furnace Backpack", "熔炉背包"},
            "maid_bed", new String[]{"Maid Bed", "女仆床"});

    /**
     * 必须共用语义键的物品名：模组用 {@code overrideDescription(...)} 让多个变体共用一个名称。
     *
     * <p>三种魂符共用 {@code item...smart_slab}，九种进度图标共用 {@code item...advancement_icon}。
     * 不指定就会找不到 {@code item.<id>} 而退化成英文 id 拼写，中文客户端看到英文名。
     * 其余四项是 26.1 已移除、CE 侧仍保留的图标，译文登记在 {@code item-text-extra.json}。
     */
    private static final Map<String, String> ITEM_NAME_KEYS = Map.ofEntries(
            Map.entry("smart_slab_empty", "item." + NS + ".smart_slab"),
            Map.entry("smart_slab_init", "item." + NS + ".smart_slab"),
            Map.entry("smart_slab_has_maid", "item." + NS + ".smart_slab"),
            Map.entry("change_chair_model", "item." + NS + ".advancement_icon"),
            Map.entry("change_maid_model", "item." + NS + ".advancement_icon"),
            Map.entry("maid_100_healthy", "item." + NS + ".advancement_icon"),
            Map.entry("kill_100", "item." + NS + ".advancement_icon"),
            Map.entry("kill_slime_300", "item." + NS + ".advancement_icon"),
            Map.entry("all_netherite_equipment", "item." + NS + ".advancement_icon"),
            Map.entry("kill_wither", "item." + NS + ".advancement_icon"),
            Map.entry("kill_dragon", "item." + NS + ".advancement_icon"),
            Map.entry("tacz_gun_icon", "item." + NS + ".advancement_icon"),
            Map.entry("memorizable_gensokyo", "item." + NS + ".memorizable_gensokyo"),
            Map.entry("spawn_lightning_bolt", "item." + NS + ".spawn_lightning_bolt"),
            Map.entry("reborn_maid", "item." + NS + ".reborn_maid"),
            Map.entry("spawn_box", "item." + NS + ".spawn_box"));

    /**
     * 转换器补写的语言键（键 → 语种 → 文本），随 converter jar 发布。
     *
     * <p>原模组 26.1 没有的键（跨版本背包提示、26.1 已移除的图标）与翻译内容本身分开放这里，
     * 避免在 Java 代码里散落玩家可见文本。
     */
    private static final String EXTRA_LANG_RESOURCE = "item-text-extra.json";

    /**
     * sounds.json 声明了 subtitle、语言文件却漏掉的键：第一个元素是 en_us，第二个是 zh_cn。
     * furnace 的字幕在 1.20 原文存在、26.1 移植时丢失，直接沿用 1.20 文本；其余三项是 A 侧
     * 自定义事件（26.1 原模组没有对应 sounds.json 条目）按音效语义补写。
     */
    private static final Map<String, String[]> SUBTITLE_FALLBACKS = Map.of(
            "subtitle.touhou_little_maid.maid.mode.furnace", new String[]{"Maid Furnace Sound", "女仆：熔炉"},
            "subtitle.touhou_little_maid.item.broom", new String[]{"Broom Takes Off", "扫帚起飞"},
            "subtitle.touhou_little_maid.item.trumpet", new String[]{"Trumpet Call", "小号召回"},
            "subtitle.touhou_little_maid.block.beacon.activate",
            new String[]{"Maid Beacon Activates", "女仆信标激活"});

    /**
     * A 侧播放但原模组 sounds.json 不存在的事件：{category, subtitle, 变体...}。
     * 空缺会让 Bukkit 找不到 SoundEvent，客户端既没有声音也没有字幕。
     *
     * <p>变体写成 {@code event:<原版声音事件 id>} 时输出 {@code {"name": ..., "type": "event"}}。
     * CE 生成资源包时只把字符串变体和 {@code type=file} 变体当作必须随包提供的 ogg；内容包不携带
     * {@code assets/minecraft}，所以不能写 {@code minecraft:item/trident/throw} 这类资源路径，
     * 否则 CE 会按 {@code assets/minecraft/sounds/<path>.ogg} 检查并告警。{@code type=event}
     * 引用交给客户端原版声音事件解析，不参与 ogg 校验。
     *
     * <p>扫帚和小号在原模组没有独立 ogg：扫帚用三叉戟投掷声，小号用山羊角 Seek 对应的
     * {@code item.goat_horn.sound.2}（见原版 {@code data/minecraft/instrument/seek_goat_horn.json}）。
     */
    private static final Map<String, String[]> EXTRA_SOUND_EVENTS = Map.of(
            "item.broom", new String[]{"player", "subtitle.touhou_little_maid.item.broom",
                    "event:minecraft:item.trident.throw"},
            "item.trumpet", new String[]{"player", "subtitle.touhou_little_maid.item.trumpet",
                    "event:minecraft:item.goat_horn.sound.2"},
            "block.beacon.activate", new String[]{"block", "subtitle.touhou_little_maid.block.beacon.activate",
                    "event:minecraft:block.beacon.activate"});
    private static final Gson COMPACT = new GsonBuilder().disableHtmlEscaping().create();

    private final Path assets;
    private final Path data;
    private final Path content;
    private final Path resourcepack;
    private final Path modelsOut;
    /** 默认模型包根目录（touhou_little_maid-1.0.0），用于把内置女仆音效并入资源包；可为 null。 */
    private final Path soundPack;
    /** GUI 贴图目录（textures/gui）；用于注册图标物品与 font image，可为 null。 */
    private final Path guiTextures;
    private final JsonObject lang;
    /** {@code item-text-extra.json}：原模组语言文件里没有、由转换器补齐的键。 */
    private final Map<String, Map<String, String>> extraLang;
    private final List<String> warnings = new ArrayList<>();
    /**
     * CE 物品定义还包含家具内部的 display、棋子和椅子模型变体；这些定义必须保留供家具渲染，
     * 但不能自动出现在玩家可获取的物品菜单里。分类只收集各生成表明确标记的公开物品。
     */
    private final Map<String, Set<String>> categoryItems = new LinkedHashMap<>();

    /**
     * @param assets 原模组 {@code assets/touhou_little_maid}
     * @param data   原模组 datagen 输出 {@code data/touhou_little_maid}
     * @param out    输出根目录
     */
    public ContentPackGenerator(Path assets, Path data, Path out) throws IOException {
        this(assets, data, out, null, null);
    }

    public ContentPackGenerator(Path assets, Path data, Path out, Path soundPack) throws IOException {
        this(assets, data, out, soundPack, null);
    }

    /**
     * @param guiTextures GUI 贴图目录（{@code textures/gui}）；可为 null，缺失时用内置清单
     */
    public ContentPackGenerator(Path assets, Path data, Path out, Path soundPack, Path guiTextures) throws IOException {
        this.assets = assets;
        this.data = data;
        this.soundPack = soundPack;
        this.guiTextures = guiTextures;
        CURRENT_ASSETS = assets;
        this.content = out.resolve("content");
        this.resourcepack = content.resolve("resourcepack").resolve("assets").resolve(NS);
        this.modelsOut = out.resolve("models");
        this.lang = readJson(assets.resolve("lang").resolve("en_us.json"));
        this.extraLang = readExtraLang();
    }

    public List<String> warnings() {
        return warnings;
    }

    public void run() throws IOException {
        Files.createDirectories(content.resolve("configuration"));
        Files.createDirectories(modelsOut);
        writePackMeta();
        copyResources();
        GuiTable.generate(this, guiTextures);

        ContentLayout layout = ContentLayout.load();
        JsonObject items = new JsonObject();
        JsonObject blocks = new JsonObject();
        JsonObject legacyFurniture = new JsonObject();
        ItemTable.generateItems(this, items);
        FurnitureTable.generate(this, items);
        MaidBedTable.convert(items, blocks, legacyFurniture);
        StaticBlockTable.merge(items, StaticBlockTable.generate(assets, content, legacyFurniture));
        ChairTable.generate(this, items, ChairTable.read());
        BoardTable.generate(this, items);
        JoyTable.writeManifest(this);
        for (String removed : REMOVED_IDS) {
            items.remove(id(removed));
        }
        addLegacySpecialBackpackModels();
        // 扫帚实体使用原模组 Bedrock 模型；A 侧 BetterModel 挂到 ItemDisplay 上。
        bedrockModel("tlm_broom", "entity/broom", "entity/broom");
        applyCategoryTags(items);
        CeTextStyles.apply(items, resourcepack.resolve("lang"));

        addCategoryItem("furniture", "chair");
        layout.write(content.resolve("configuration"), items, blocks, legacyFurniture, categoryItems);
        ContentLayout.addLanguageKeys(resourcepack.resolve("lang"));

        JsonObject recipesFile = new JsonObject();
        recipesFile.add("recipes", RecipeTable.generate(this));
        writeConfig("recipes.yml", recipesFile);
        EmojiTable.write(this);
        BubbleImageTable.write(this);
        applySoundSubtitleFixes();
    }

    /**
     * 补齐 sounds.json 与 zh_cn/en_us 的字幕：26.1 原模组把 furnace 字幕键从语言文件里弄丢了；
     * A 的扫帚、小号、女仆信标使用自定义事件名，原模组没有条目。两者都会让客户端只显示裸键或静默。
     */
    private void applySoundSubtitleFixes() throws IOException {
        Path soundsPath = resourcepack.resolve("sounds.json");
        if (!Files.isRegularFile(soundsPath)) {
            warnings.add("缺少 sounds.json，跳过音效字幕补齐：" + soundsPath);
            return;
        }
        JsonObject sounds = readJson(soundsPath);
        EXTRA_SOUND_EVENTS.forEach((event, spec) -> {
            if (sounds.has(event)) {
                return;
            }
            JsonObject entry = new JsonObject();
            entry.addProperty("category", spec[0]);
            entry.addProperty("subtitle", spec[1]);
            JsonArray variants = new JsonArray();
            for (int i = 2; i < spec.length; i++) {
                String variant = spec[i];
                if (variant.startsWith("event:")) {
                    JsonObject reference = new JsonObject();
                    reference.addProperty("name", variant.substring("event:".length()));
                    reference.addProperty("type", "event");
                    variants.add(reference);
                } else {
                    variants.add(variant);
                }
            }
            entry.add("sounds", variants);
            sounds.add(event, entry);
        });
        for (String code : List.of("en_us", "zh_cn")) {
            Path file = resourcepack.resolve("lang").resolve(code + ".json");
            if (!Files.isRegularFile(file)) {
                continue;
            }
            JsonObject translations = readJson(file);
            boolean chinese = "zh_cn".equals(code);
            for (Map.Entry<String, JsonElement> event : sounds.entrySet()) {
                if (!event.getValue().isJsonObject()) {
                    continue;
                }
                JsonElement subtitle = event.getValue().getAsJsonObject().get("subtitle");
                if (subtitle == null || !subtitle.isJsonPrimitive()) {
                    continue;
                }
                String key = subtitle.getAsString();
                JsonElement existing = translations.get(key);
                if (existing != null && existing.isJsonPrimitive() && !existing.getAsString().isBlank()) {
                    continue;
                }
                if (event.getKey().startsWith("maid.peco.")) continue;
                String[] text = SUBTITLE_FALLBACKS.get(key);
                if (text == null) {
                    warnings.add("音效 " + event.getKey() + " 的字幕缺少 " + code + " 翻译：" + key);
                    continue;
                }
                translations.addProperty(key, chinese ? text[1] : text[0]);
            }
            // PECO 和默认包的事件语义相同，各自拥有字幕键。
            for (String event : sounds.keySet()) {
                if (event.startsWith("maid.peco.")) {
                    String key = "subtitle.touhou_little_maid." + event;
                    String base = key.replace(".maid.peco.", ".maid.");
                    if (!translations.has(key) && translations.has(base)) {
                        translations.add(key, translations.get(base).deepCopy());
                    }
                }
            }
            Files.writeString(file, GSON.toJson(translations), StandardCharsets.UTF_8);
        }
        JsonObject sorted = new JsonObject();
        sounds.keySet().stream().sorted().forEach(key -> sorted.add(key, sounds.get(key)));
        Files.writeString(soundsPath, GSON.toJson(sorted), StandardCharsets.UTF_8);
    }


    /**
     * 把默认模型包里的女仆音效并入资源包，并把 sounds.json 里原本指向 maid/empty 的事件
     * 换成实际 ogg 变体。原模组靠客户端音效包替换，服务端重写没有客户端，只能静态打包。
     */
    private void applySoundPack() throws IOException {
        Path source = soundPack.resolve("assets").resolve(NS).resolve("sounds").resolve("maid");
        if (!Files.isDirectory(source)) {
            warnings.add("缺少默认模型包女仆音效：" + source);
            return;
        }
        Path target = resourcepack.resolve("sounds").resolve("maid");
        copyDirectory(source, target);
        Path jsonPath = resourcepack.resolve("sounds.json");
        if (!Files.isRegularFile(jsonPath)) {
            return;
        }
        JsonObject root = readJson(jsonPath);
        Map<String, List<String>> variants = new LinkedHashMap<>();
        List<String> idle = soundsUnder(source.resolve("mode"), "idle");
        List<String> attack = soundsUnder(source.resolve("mode"), "attack");
        List<String> feed = soundsUnder(source.resolve("mode"), "feed");
        variants.put("maid.mode.idle", idle);
        variants.put("maid.mode.attack", attack);
        variants.put("maid.mode.range_attack", attack);
        variants.put("maid.mode.danmaku_attack", attack);
        variants.put("maid.mode.feed", feed);
        variants.put("maid.mode.feed_animal", feed);
        for (String reuse : List.of("farm", "shears", "milk", "torch", "extinguishing", "snow", "break", "furnace", "brewing")) {
            variants.put("maid.mode." + reuse, idle);
        }
        variants.put("maid.ai.find_target", soundsUnder(source.resolve("ai"), "find_target"));
        List<String> hurt = soundsUnder(source.resolve("ai"), "hurt");
        variants.put("maid.ai.hurt", hurt);
        variants.put("maid.ai.hurt_fire", hurt);
        variants.put("maid.ai.hurt_player", soundsUnder(source.resolve("ai"), "hurt_player"));
        variants.put("maid.ai.tamed", soundsUnder(source.resolve("ai"), "tamed"));
        variants.put("maid.ai.item_get", soundsUnder(source.resolve("ai"), "item_get"));
        variants.put("maid.ai.death", soundsUnder(source.resolve("ai"), "death"));
        variants.put("maid.environment.cold", soundsUnder(source.resolve("environment"), "cold"));
        variants.put("maid.environment.hot", soundsUnder(source.resolve("environment"), "hot"));
        variants.put("maid.environment.rain", soundsUnder(source.resolve("environment"), "rain"));
        variants.put("maid.environment.snow", soundsUnder(source.resolve("environment"), "snow"));
        variants.put("maid.environment.morning", soundsUnder(source.resolve("environment"), "morning"));
        variants.put("maid.environment.night", soundsUnder(source.resolve("environment"), "night"));
        variants.put("maid.credit", soundsUnder(source.resolve("other"), "credit"));
        variants.forEach((event, files) -> {
            if (files.isEmpty()) {
                return;
            }
            JsonObject entry = root.getAsJsonObject(event);
            if (entry == null) {
                entry = new JsonObject();
                entry.addProperty("category", "neutral");
                root.add(event, entry);
            }
            JsonArray sounds = new JsonArray();
            files.forEach(sounds::add);
            entry.add("sounds", sounds);
        });
        JsonObject sorted = new JsonObject();
        root.keySet().stream().sorted().forEach(key -> sorted.add(key, root.get(key)));
        Files.writeString(jsonPath, GSON.toJson(sorted), StandardCharsets.UTF_8);
    }

    /** 注册模组随附的 LittleMaid PECO 音效包，并使用独立事件键供服务端按女仆选择。 */
    private void applyPecoSoundPack() throws IOException {
        Path source = assets.resolve("tlm_custom_pack")
                .resolve("touhou_little_maid-1.0.0")
                .resolve("assets")
                .resolve("littlemaid_peco")
                .resolve("sounds")
                .resolve("maid");
        if (!Files.isDirectory(source)) {
            warnings.add("缺少 LittleMaid PECO 音效包：" + source);
            return;
        }

        Path target = resourcepack.resolve("sounds").resolve("maid_peco");
        copyDirectory(source, target);
        Path jsonPath = resourcepack.resolve("sounds.json");
        if (!Files.isRegularFile(jsonPath)) {
            return;
        }

        JsonObject root = readJson(jsonPath);
        Map<String, List<String>> variants = new LinkedHashMap<>();
        Path mode = source.resolve("mode");
        Path ai = source.resolve("ai");
        Path environment = source.resolve("environment");
        List<String> idle = pecoSounds(mode, "idle");
        List<String> attack = pecoSounds(mode, "attack");
        List<String> rangeAttack = pecoSounds(mode, "range_attack");
        List<String> farm = pecoSounds(mode, "farm");
        List<String> feed = pecoSounds(mode, "feed");
        variants.put("maid.peco.mode.idle", idle);
        variants.put("maid.peco.mode.attack", attack);
        variants.put("maid.peco.mode.range_attack", combined(rangeAttack, attack));
        variants.put("maid.peco.mode.danmaku_attack", combined(attack, rangeAttack));
        variants.put("maid.peco.mode.farm", combined(idle, farm));
        variants.put("maid.peco.mode.feed", combined(idle, feed));
        variants.put("maid.peco.mode.feed_animal", combined(idle, feed));
        variants.put("maid.peco.mode.shears", idle);
        variants.put("maid.peco.mode.milk", idle);
        variants.put("maid.peco.mode.torch", combined(idle, pecoSounds(mode, "torch")));
        variants.put("maid.peco.mode.extinguishing", idle);
        variants.put("maid.peco.mode.snow", idle);
        variants.put("maid.peco.mode.break", idle);
        variants.put("maid.peco.mode.furnace", combined(idle, pecoSounds(mode, "furnace")));
        variants.put("maid.peco.mode.brewing", idle);
        variants.put("maid.peco.ai.find_target", pecoSounds(ai, "find_target"));
        variants.put("maid.peco.ai.hurt", pecoSounds(ai, "hurt"));
        variants.put("maid.peco.ai.hurt_fire", combined(pecoSounds(ai, "hurt_fire"), pecoSounds(ai, "hurt")));
        variants.put("maid.peco.ai.tamed", pecoSounds(ai, "tamed"));
        variants.put("maid.peco.ai.item_get", pecoSounds(ai, "item_get"));
        variants.put("maid.peco.ai.death", pecoSounds(ai, "death"));
        variants.put("maid.peco.environment.morning", pecoSounds(environment, "morning"));
        variants.put("maid.peco.environment.night", pecoSounds(environment, "night"));

        variants.forEach((event, files) -> {
            if (files.isEmpty()) {
                return;
            }
            JsonObject entry = new JsonObject();
            entry.addProperty("category", "neutral");
            entry.addProperty("subtitle", "subtitle.touhou_little_maid." + event);
            JsonArray sounds = new JsonArray();
            files.forEach(sounds::add);
            entry.add("sounds", sounds);
            root.add(event, entry);
        });
        JsonObject sorted = new JsonObject();
        root.keySet().stream().sorted().forEach(key -> sorted.add(key, root.get(key)));
        Files.writeString(jsonPath, GSON.toJson(sorted), StandardCharsets.UTF_8);
    }

    private static List<String> pecoSounds(Path directory, String prefix) throws IOException {
        if (!Files.isDirectory(directory)) {
            return List.of();
        }
        try (Stream<Path> files = Files.list(directory)) {
            return files.filter(path -> path.getFileName().toString().matches(prefix + "\\d*\\.ogg"))
                    .sorted()
                    .map(path -> NS + ":maid_peco/" + directory.getFileName() + "/"
                            + path.getFileName().toString().replace(".ogg", ""))
                    .toList();
        }
    }

    private static List<String> combined(List<String> first, List<String> second) {
        return java.util.stream.Stream.concat(first.stream(), second.stream()).distinct().toList();
    }

    private static List<String> soundsUnder(Path dir, String prefix) throws IOException {
        if (!Files.isDirectory(dir)) {
            return List.of();
        }
        try (Stream<Path> files = Files.list(dir)) {
            return files.filter(path -> {
                        String name = path.getFileName().toString();
                        return name.endsWith(".ogg") && name.matches(prefix + "\\d*\\.ogg");
                    })
                    .sorted()
                    .map(path -> NS + ":maid/" + dir.getFileName() + "/" + path.getFileName().toString().replace(".ogg", ""))
                    .toList();
        }
    }

    private static void copyDirectory(Path source, Path target) throws IOException {
        try (Stream<Path> files = Files.walk(source)) {
            for (Path file : files.filter(Files::isRegularFile).toList()) {
                Path relative = source.relativize(file);
                Path destination = target.resolve(relative);
                Files.createDirectories(destination.getParent());
                Files.copy(file, destination, StandardCopyOption.REPLACE_EXISTING);
            }
        }
    }

    // ---------------------------------------------------------------- 资源复制

    private void writePackMeta() throws IOException {
        String yml = "author: TartaricAcid\nversion: " + packVersion + "\n"
                + "description: MaidTales content (generated by MaidTalesCore converter)\n"
                + "namespace: " + NS + "\n";
        Files.writeString(content.resolve("pack.yml"), yml, StandardCharsets.UTF_8);
    }

    /** 物品/方块贴图、Java 模型、语言、声音原样复制进资源包；Bedrock 贴图已内嵌在 bbmodel 里，不复制。 */
    private void copyResources() throws IOException {
        // textures/bedrock/block 也要复制：部分手持模型（如 snack_cabinet_in_hand）直接引用 Bedrock 方块贴图
        for (String dir : new String[]{"textures/item", "textures/block", "textures/bedrock/block",
                "models/item", "models/block", "lang", "sounds"}) {
            copyDir(assets.resolve(dir), resourcepack.resolve(dir));
        }
        Path sounds = assets.resolve("sounds.json");
        if (Files.isRegularFile(sounds)) {
            Files.copy(sounds, resourcepack.resolve("sounds.json"), StandardCopyOption.REPLACE_EXISTING);
        }
        // GUI 贴图不在原模组 assets 里（由插件资源包提供），单独从传入目录并入，
        // 让 build/generated/content 本身也能作为完整内容包使用。
        if (guiTextures != null && Files.isDirectory(guiTextures)) {
            copyDir(guiTextures, resourcepack.resolve("textures").resolve("gui"));
        }
        if (soundPack != null) {
            applySoundPack();
        }
        applyPecoSoundPack();
        applyFallbackLang();
    }

    private void applyFallbackLang() throws IOException {
        for (String code : List.of("en_us", "zh_cn")) {
            Path file = resourcepack.resolve("lang").resolve(code + ".json");
            if (!Files.isRegularFile(file)) {
                continue;
            }
            JsonObject json = readJson(file);
            FALLBACK_NAMES.forEach((id, names) -> {
                String key = "item." + NS + "." + id;
                if (!json.has(key)) {
                    json.addProperty(key, "zh_cn".equals(code) ? names[1] : names[0]);
                }
            });
            for (Map.Entry<String, Map<String, String>> entry : extraLang.entrySet()) {
                String text = entry.getValue().get(code);
                if (text != null && !json.has(entry.getKey())) {
                    json.addProperty(entry.getKey(), text);
                }
            }
            Files.writeString(file, GSON.toJson(json), StandardCharsets.UTF_8);
        }
    }

    /** 读取随包发布的补充语言键；资源缺失说明打出来的包会缺翻译，直接失败而不是静默产出。 */
    static Map<String, Map<String, String>> readExtraLang() throws IOException {
        try (InputStream input = ContentPackGenerator.class.getClassLoader().getResourceAsStream(EXTRA_LANG_RESOURCE)) {
            if (input == null) {
                throw new IOException("缺少转换器资源：" + EXTRA_LANG_RESOURCE);
            }
            JsonObject root = JsonParser.parseReader(new InputStreamReader(input, StandardCharsets.UTF_8)).getAsJsonObject();
            Map<String, Map<String, String>> out = new LinkedHashMap<>();
            for (Map.Entry<String, JsonElement> entry : root.entrySet()) {
                if (!entry.getValue().isJsonObject()) {
                    continue;
                }
                Map<String, String> texts = new LinkedHashMap<>();
                for (Map.Entry<String, JsonElement> text : entry.getValue().getAsJsonObject().entrySet()) {
                    if (text.getValue().isJsonPrimitive()) {
                        texts.put(text.getKey(), text.getValue().getAsString());
                    }
                }
                out.put(entry.getKey(), texts);
            }
            return out;
        }
    }

    private static void copyDir(Path from, Path to) throws IOException {
        if (!Files.isDirectory(from)) {
            return;
        }
        try (Stream<Path> walk = Files.walk(from)) {
            for (Path source : walk.toList()) {
                Path target = to.resolve(from.relativize(source).toString());
                if (Files.isDirectory(source)) {
                    Files.createDirectories(target);
                } else {
                    Files.createDirectories(target.getParent());
                    Files.copy(source, target, StandardCopyOption.REPLACE_EXISTING);
                }
            }
        }
    }

    // ---------------------------------------------------------------- 供各张表使用的工具

    Path assets() {
        return assets;
    }

    /** 资源包 assets 根目录；派生贴图（按行锁层）写到这里。 */
    Path resourcepack() {
        return resourcepack;
    }

    Path data() {
        return data;
    }

    /** 输出根目录（content/ 与 models/ 的上级），祭坛配方清单写在这里。 */
    Path outputRoot() {
        return content.getParent();
    }

    void warn(String message) {
        warnings.add(message);
    }

    /**
     * 显示名：原模组的物品优先用 item.* 键，方块物品用 block.* 键，交给客户端资源包里的语言文件翻译。
     *
     * <p>共用语义键的物品（三种魂符、九种进度图标、跨版本图标）先按 {@link #ITEM_NAME_KEYS} 取键，
     * 因为这些 id 在语言文件里没有同名条目。
     */
    String itemName(String id) {
        String semantic = ITEM_NAME_KEYS.get(id);
        if (semantic != null && (lang.has(semantic) || extraLang.containsKey(semantic))) {
            return "<!i><lang:" + semantic + ">";
        }
        String key = lang.has("item." + NS + "." + id) ? "item." + NS + "." + id
                : lang.has("block." + NS + "." + id) ? "block." + NS + "." + id
                : null;
        if (key == null && FALLBACK_NAMES.containsKey(id)) {
            key = "item." + NS + "." + id;
        }
        if (key == null) {
            // 内部/家具展示物品也可能没有翻译键：给一个可读名称，不把裸 id 直接暴露给玩家。
            StringBuilder pretty = new StringBuilder();
            for (String part : id.split("_")) {
                if (part.isEmpty()) continue;
                if (!pretty.isEmpty()) pretty.append(' ');
                pretty.append(Character.toUpperCase(part.charAt(0))).append(part.substring(1));
            }
            return "<!i>" + pretty;
        }
        return "<!i><lang:" + key + ">";
    }

    /** 复制 1.20 特殊背包物品图标；26.1 主资源没有这些图标。 */
    private void addLegacySpecialBackpackModels() throws IOException {
        Path legacy = Path.of("../../TouhouLittleMaid-1.20/src/main/resources/assets/touhou_little_maid");
        if (!Files.isDirectory(legacy)) {
            return;
        }
        for (String id : List.of("crafting_table_backpack", "ender_chest_backpack",
                "furnace_backpack", "tank_backpack")) {
            Path texture = legacy.resolve("textures/item/" + id + ".png");
            Path model = legacy.resolve("models/item/" + id + ".json");
            if (!Files.isRegularFile(texture) || !Files.isRegularFile(model)) {
                continue;
            }
            Path targetTexture = resourcepack.resolve("textures/item/" + id + ".png");
            Files.createDirectories(targetTexture.getParent());
            Files.copy(texture, targetTexture, StandardCopyOption.REPLACE_EXISTING);
            JsonObject modelJson = readJson(model).getAsJsonObject();
            JsonObject textures = modelJson.getAsJsonObject("textures");
            if (textures != null && textures.has("layer0")) {
                textures.addProperty("layer0", NS + ":item/" + id);
            }
            writeItemModel(id, modelJson);
            writeItemModel(id + "_icon", modelJson);
        }
    }

    /** 读取原模组 items/<id>.json 的 model 字段并转换成 CE 的物品模型写法。 */
    JsonElement itemModel(String id) throws IOException {
        Path def = assets.resolve("items").resolve(id + ".json");
        if (!Files.isRegularFile(def)) {
            // 祭坛有专门写的空模型（手里看不到东西），不要用占位图标覆盖
            if ("altar".equals(id)) {
                return new com.google.gson.JsonPrimitive(NS + ":item/altar");
            }
            // 椅子/家具物品在原模组里是代码注册的，没有 items/<id>.json；
            // 生成一张统一的占位图标，避免 CE 报「缺少模型文件」
            String texture = hasTexture("item/change_chair_model")
                    ? "item/change_chair_model" : "item/entity_placeholder";
            if (FALLBACK_NAMES.containsKey(id) && !hasTexture("item/" + id)
                    && hasTexture("item/maid_backpack_small")) {
                texture = "item/maid_backpack_small";
            }
            return ItemModels.staticIcon(this, id, texture);
        }
        return ItemModels.convert(this, id, readJson(def).getAsJsonObject("model"));
    }

    /**
     * 双面平面物品模型：north/south 两面共用同一张图，避免 ItemDisplay 从背面看透明。
     * 只给需要作为立体展示/载具的物品用，不覆盖普通 GUI 图标模型。
     */

    /** 往资源包写一个 Java 物品模型（用于替换原模组 builtin/entity 一类客户端专属模型）。 */
    void writeItemModel(String name, JsonObject model) throws IOException {
        Path file = resourcepack.resolve("models").resolve("item").resolve(name + ".json");
        Files.createDirectories(file.getParent());
        Files.writeString(file, GSON.toJson(model), StandardCharsets.UTF_8);
    }

    boolean hasTexture(String path) {
        return Files.isRegularFile(assets.resolve("textures").resolve(path + ".png"));
    }

    /** 家具元素没有独立的渲染缩放，底座几何和旋转支点一起缩小，UV 仍使用原图像素。 */
    static void scaleGarageBase(JsonObject model) {
        for (String part : List.of("elements", "groups")) {
            for (JsonElement element : model.getAsJsonArray(part)) {
                JsonObject node = element.getAsJsonObject();
                for (String field : List.of("from", "to", "origin")) {
                    if (!node.has(field)) continue;
                    JsonArray vector = node.getAsJsonArray(field);
                    for (int i = 0; i < vector.size(); i++) {
                        vector.set(i, new com.google.gson.JsonPrimitive(vector.get(i).getAsDouble() * 0.5));
                    }
                }
                if (node.has("inflate")) node.addProperty("inflate", node.get("inflate").getAsDouble() * 0.5);
            }
        }
    }

    /**
     * 把原模组 models/bedrock 下的方块/实体 Bedrock 模型转换为 bbmodel 写入 models/。
     *
     * @param modelPath 相对 models/bedrock 的路径（不含 .json），如 {@code block/shrine}
     * @param texture   相对 textures/bedrock 的路径（不含 .png）
     * @return BetterModel 模型键；源文件缺失时返回 null
     */
    String bedrockModel(String key, String modelPath, String texture) throws IOException {
        Path geo = assets.resolve("models").resolve("bedrock").resolve(modelPath + ".json");
        Path png = assets.resolve("textures").resolve("bedrock").resolve(texture + ".png");
        if (!Files.isRegularFile(geo) || !Files.isRegularFile(png)) {
            warn(key + ": 缺少 Bedrock 模型或贴图（" + modelPath + " / " + texture + "）");
            return null;
        }
        BedrockGeometry geometry = BedrockGeometry.parse(readJson(geo));
        JsonObject bbmodel = new BbModelWriter(key, geometry, Files.readAllBytes(png), List.of(), List.of()).write();
        if ("tlm_block_garage_kit".equals(key)) {
            scaleGarageBase(bbmodel);
        }
        if ("tlm_broom".equals(key)) {
            BbModelWriter.addBroomSeats(bbmodel);
        }
        if ("tlm_block_picnic_basket".equals(key)) {
            BbModelWriter.fixPicnicBasketFaces(bbmodel);
        }
        Files.writeString(modelsOut.resolve(key + ".bbmodel"), COMPACT.toJson(bbmodel), StandardCharsets.UTF_8);
        return key;
    }

    /**
     * 按模型 id（如 {@code touhou_little_maid:mahjong_table}）取实体模型包围盒（像素，Bedrock 坐标）。
     *
     * <p>椅子 / 娱乐家具的模型是实体模型，位于 {@code assets/<ns>/models/entity/<path>.json}，
     * 与方块家具的 {@code models/bedrock/} 不同，所以单独走一条路径。
     *
     * @return 包围盒 {minX,minY,minZ,maxX,maxY,maxZ}；模型缺失时返回 null
     */
    float[] entityModelBounds(String modelId) throws IOException {
        int colon = modelId.indexOf(':');
        String ns = colon < 0 ? "minecraft" : modelId.substring(0, colon);
        String path = colon < 0 ? modelId : modelId.substring(colon + 1);
        // 清单里的 source_model 是完整资源路径（models/entity/x.json），归一化成模型名
        if (path.startsWith("models/entity/")) {
            path = path.substring("models/entity/".length());
        }
        if (path.endsWith(".json")) {
            path = path.substring(0, path.length() - ".json".length());
        }
        for (Path root : modelPackRoots()) {
            Path geo = root.resolve(ns).resolve("models").resolve("entity").resolve(path + ".json");
            if (Files.isRegularFile(geo)) {
                return bounds(BedrockGeometry.parse(readJson(geo)));
            }
        }
        // 模型包内命名空间与模型 id 前缀不一定一致，最后全包兜底
        for (Path root : modelPackRoots()) {
            Path geo = findBySuffix(root, "models/entity/" + path + ".json");
            if (geo != null) {
                return bounds(BedrockGeometry.parse(readJson(geo)));
            }
        }
        return null;
    }

    /**
     * 实体模型所在的模型包根目录（含各命名空间子目录的那一层）。
     *
     * <p>传入的 assets 目录是原模组本体（{@code .../assets/touhou_little_maid}），
     * 而椅子 / 娱乐家具的模型在 {@code .../touhou_little_maid/tlm_custom_pack/<包名>/assets/<ns>/models/entity/}，
     * 层级固定但包名可变，所以按 {@code tlm_custom_pack} 定位。
     */
    private java.util.List<Path> modelPackRoots() {
        java.util.List<Path> roots = new ArrayList<>();
        Path cursor = assets;
        for (int depth = 0; depth < 6 && cursor != null; depth++) {
            Path packDir = cursor.resolve("tlm_custom_pack");
            if (Files.isDirectory(packDir)) {
                try (java.util.stream.Stream<Path> packs = Files.list(packDir)) {
                    packs.filter(Files::isDirectory)
                            .map(p -> p.resolve("assets"))
                            .filter(Files::isDirectory)
                            .forEach(roots::add);
                } catch (IOException ignored) {
                    // 目录不可读就跳过
                }
            }
            cursor = cursor.getParent();
        }
        return roots;
    }

    /** 在目录下按路径后缀查找第一个匹配文件（命名空间不一致时兜底）。 */
    private static Path findBySuffix(Path root, String suffix) throws IOException {
        String normalized = slash(suffix);
        try (java.util.stream.Stream<Path> walk = Files.walk(root, 6)) {
            return walk.filter(Files::isRegularFile)
                    .filter(p -> slash(p.toString()).endsWith(normalized))
                    .findFirst()
                    .orElse(null);
        }
    }

    /** 把平台路径分隔符统一成正斜杠，便于按后缀比较。 */
    private static String slash(String path) {
        return path.indexOf(java.io.File.separatorChar) >= 0
                ? path.replace(java.io.File.separatorChar, '/') : path;
    }

    /** 几何体的包围盒（像素，Bedrock 坐标），用于推导家具碰撞箱。 */
    float[] bedrockBounds(String modelPath) throws IOException {
        Path geo = assets.resolve("models").resolve("bedrock").resolve(modelPath + ".json");
        return bounds(BedrockGeometry.parse(readJson(geo)));
    }

    /** 几何体所有立方体的包围盒（像素），会滤掉建模辅助用的大立方体。 */
    static float[] bounds(BedrockGeometry geometry) {
        float[] b = {Float.MAX_VALUE, Float.MAX_VALUE, Float.MAX_VALUE, -Float.MAX_VALUE, -Float.MAX_VALUE, -Float.MAX_VALUE};
        for (BedrockGeometry.Bone bone : geometry.bones()) {
            for (BedrockGeometry.Cube cube : bone.cubes()) {
                // 超过 4 格的立方体是建模辅助（如 gomoku 里 151px 的外壳），不计入碰撞箱
                if (cube.size()[0] > 64 || cube.size()[1] > 64 || cube.size()[2] > 64) {
                    continue;
                }
                for (int i = 0; i < 3; i++) {
                    b[i] = Math.min(b[i], cube.origin()[i]);
                    b[i + 3] = Math.max(b[i + 3], cube.origin()[i] + cube.size()[i]);
                }
            }
        }
        return b;
    }

    // ---------------------------------------------------------------- 输出

    /** 写 A 通过 runtime 目录读取的生成数据（与 CE 内容包同级的 JSON）。 */
    void writeRuntimeJson(String name, JsonObject json) throws IOException {
        Files.writeString(this.content.getParent().resolve(name), COMPACT.toJson(json), StandardCharsets.UTF_8);
    }

    void writeConfig(String name, JsonObject root) throws IOException {
        Path file = content.resolve("configuration").resolve(name);
        Files.createDirectories(file.getParent());
        Files.writeString(file, CeYamlWriter.toYaml(root), StandardCharsets.UTF_8);
    }

    /** 写到输出根目录，供插件随 jar 发布（与 altar_recipes.json 同级）。 */
    void writeRootFile(String name, JsonObject root) throws IOException {
        Files.createDirectories(outputRoot());
        Path file = outputRoot().resolve(name);
        Files.writeString(file, GSON.toJson(root), StandardCharsets.UTF_8);
    }

    /** 保留生成表声明的分类 tags；菜单顺序由 ContentLayout 的显式列表控制。 */
    private void applyCategoryTags(JsonObject items) {
        for (Map.Entry<String, Set<String>> entry : this.categoryItems.entrySet()) {
            String tag = NS + ":" + entry.getKey();
            for (String itemId : entry.getValue()) {
                JsonElement element = items.get(itemId);
                if (element == null || !element.isJsonObject()) {
                    continue;
                }
                JsonObject item = element.getAsJsonObject();
                JsonObject settings = item.has("settings") && item.get("settings").isJsonObject()
                        ? item.getAsJsonObject("settings") : new JsonObject();
                JsonArray tags = settings.has("tags") && settings.get("tags").isJsonArray()
                        ? settings.getAsJsonArray("tags") : new JsonArray();
                if (!contains(tags, tag)) {
                    tags.add(tag);
                }
                settings.add("tags", tags);
                item.add("settings", settings);
            }
        }
    }

    private static boolean contains(JsonArray array, String value) {
        for (JsonElement e : array) {
            if (e.isJsonPrimitive() && value.equals(e.getAsString())) return true;
        }
        return false;
    }

    /** 把一个确实面向玩家的物品加入 CE 菜单；内部 display/model 定义不要调用此方法。 */
    void addCategoryItem(String category, String path) {
        this.categoryItems.computeIfAbsent(category, key -> new java.util.LinkedHashSet<>()).add(id(path));
    }

    static JsonObject readJson(Path path) throws IOException {
        try (Reader reader = Files.newBufferedReader(path, StandardCharsets.UTF_8)) {
            return JsonParser.parseReader(reader).getAsJsonObject();
        }
    }

    static String id(String path) {
        return NS + ":" + path;
    }

    static Set<String> set(String... values) {
        return Set.of(values);
    }

    static String lower(String s) {
        return s.toLowerCase(Locale.ROOT);
    }

    static <K, V> Map<K, V> ordered() {
        return new LinkedHashMap<>();
    }

    /** 内容包版本（写入 pack.yml，由构建传入；缺省 1.0）。 */
    private static String packVersion = "1.0";

    /** 本地入口：{@code <原模组 assets 目录> <原模组 data 目录> <输出目录>}。 */
    public static void main(String[] args) throws IOException {
        if (args.length < 3) {
            System.err.println("用法: ContentPackGenerator <assets> <data> <输出目录> [tlm_models.json] [version] [音效包] [GUI 贴图目录]");
            System.exit(2);
        }
        if (args.length >= 5) {
            packVersion = args[4];
        }
        if (args.length >= 4) {
            MANIFEST = Path.of(args[3]);
        }
        Path soundPack = args.length >= 6 ? Path.of(args[5]) : null;
        Path guiTextures = args.length >= 7 ? Path.of(args[6]) : null;
        ContentPackGenerator generator = new ContentPackGenerator(Path.of(args[0]), Path.of(args[1]), Path.of(args[2]), soundPack, guiTextures);
        generator.run();
        System.out.println("[内容包] 生成完成，警告 " + generator.warnings().size() + " 条");
        generator.warnings().forEach(w -> System.out.println("  - " + w));
    }
}
