package io.github.tlm.converter.content;

import com.google.gson.JsonObject;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Set;
import java.util.regex.Pattern;
import java.util.stream.Stream;

/**
 * 只把 GUI 贴图注册成 font image（guis.yml 的 images 段），供标题叠加与页面背景使用。
 *
 * <p>贴图由资源包提供（{@code textures/gui/*.png}），本表只负责注册，不复制原图。
 * 这些贴图是界面素材，不生成 CE 物品：物品只会出现在创造栏与掉落/交易里并造成误导。
 *
 * <p>{@code maid_gui_main} 是原模组 256×256 的整页底图，与插件的箱子菜单画布不匹配，
 * 不注册也不随包发布。
 */
final class GuiTable {

    private static final String NS = ContentPackGenerator.NS;

    /** 贴图目录不可用时的兜底清单；与资源包 textures/gui/ 下的 png 一致。 */
    private static final List<String> FALLBACK_TEXTURES = List.of(
            "all_day", "bauble", "bauble_menu", "day", "enderchest", "furnace", "info",
            "lock1", "lock2", "lock3", "main_menu", "night", "none",
            "pickup", "riding", "sethome", "skin", "tank", "workbench",
            "working", "works");

    /** 原模组 256×256 整页底图，画布与插件不兼容，不注册为 font image。 */
    private static final String RAW_MOD_GUI = "maid_gui_main";

    /** font image 画布高度，必须与资源包里的整页 GUI 一致。 */
    private static final int IMAGE_HEIGHT = 110;

    private static final Pattern TEXTURE_NAME = Pattern.compile("[a-z0-9_]+");

    private GuiTable() {
    }

    /**
     * 写 {@code configuration/guis.yml} 的 images 段；不再生成任何 CE 物品。
     *
     * @param textures GUI 贴图目录；为 null 或不存在时使用内置清单
     */
    static void generate(ContentPackGenerator generator, Path textures) throws IOException {
        List<String> names = new ArrayList<>(textureNames(textures, generator));
        names.remove(RAW_MOD_GUI);
        generator.writeConfig("guis.yml", images(names));
    }

    /** 读取贴图目录里的 png 名；目录缺失或为空时退回内置清单并记录警告。 */
    private static List<String> textureNames(Path textures, ContentPackGenerator generator) throws IOException {
        if (textures == null || !Files.isDirectory(textures)) {
            generator.warn("GUI 贴图目录不存在，使用内置清单：" + textures);
            return FALLBACK_TEXTURES;
        }
        Set<String> names = new LinkedHashSet<>();
        try (Stream<Path> files = Files.list(textures)) {
            files.filter(Files::isRegularFile)
                    .map(path -> path.getFileName().toString())
                    .filter(name -> name.endsWith(".png"))
                    .map(name -> name.substring(0, name.length() - ".png".length()).toLowerCase(Locale.ROOT))
                    .filter(name -> TEXTURE_NAME.matcher(name).matches())
                    .sorted()
                    .forEach(names::add);
        }
        if (names.isEmpty()) {
            generator.warn("GUI 贴图目录里没有 png，使用内置清单：" + textures);
            return FALLBACK_TEXTURES;
        }
        List<String> missing = new ArrayList<>();
        for (String fallback : FALLBACK_TEXTURES) {
            if (!names.contains(fallback)) {
                missing.add(fallback);
            }
        }
        if (!missing.isEmpty()) {
            generator.warn("GUI 贴图目录缺少内置清单中的贴图：" + String.join(", ", missing));
        }
        return new ArrayList<>(names);
    }

    private static JsonObject images(List<String> textures) {
        JsonObject images = new JsonObject();
        for (String name : textures) {
            addImage(images, name, NS + ":gui/" + name + ".png");
        }
        JsonObject root = new JsonObject();
        root.add("images", images);
        return root;
    }

    private static void addImage(JsonObject images, String id, String file) {
        JsonObject image = new JsonObject();
        image.addProperty("file", file);
        image.addProperty("height", IMAGE_HEIGHT);
        image.addProperty("ascent", -3);
        image.addProperty("font", "minecraft:default");
        images.add(NS + ":" + id, image);
    }
}
