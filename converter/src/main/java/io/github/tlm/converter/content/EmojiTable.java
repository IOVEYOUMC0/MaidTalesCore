package io.github.tlm.converter.content;

import com.google.gson.JsonArray;
import com.google.gson.JsonObject;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import java.util.Locale;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import java.util.stream.Stream;

/**
 * 把原模组的表情贴图固化成 CE 配置 {@code configuration/maid_emoji.yml}。
 *
 * <p>数据来源是 {@code assets/touhou_little_maid/textures/chat_bubble/maid_emoji/} 下的
 * png/gif：文件名里的 {@code -WxH} 只在生成期解析一次，尺寸、字模和权重全部写进配置，
 * 运行时不再依赖目录扫描或文件名约定。字模按文件名顺序从 U+E200 递增，与内容包里
 * 打包的 {@code font/maid_emoji.json} 保持一致（该字体文件同样按文件名顺序排列）。
 */
final class EmojiTable {

    /** CE 位图字体按文件名顺序使用的第一个私用区码点。 */
    private static final int FIRST_GLYPH = 0xE200;
    private static final int LAST_GLYPH = 0xF8FF;
    /** 原模组 {@code EmojiReloadListener} 的缺省与上下限，生成期沿用同一约定。 */
    private static final int DEFAULT_SIZE = 24;
    private static final int MIN_SIZE = 8;
    private static final int MAX_SIZE = 256;
    /** 原模组按条目等权抽取；配置里统一写 10，便于服主按需调整相对权重。 */
    private static final int DEFAULT_WEIGHT = 10;
    private static final Pattern SIZE_PATTERN = Pattern.compile("^.*-(\\d+)x(\\d+)\\.(png|gif)$");

    private EmojiTable() {
    }

    /** 扫描原模组表情目录并写出 {@code maid_emoji.yml}；目录缺失时写空表并记录警告。 */
    static void write(ContentPackGenerator gen) throws IOException {
        Path directory = gen.assets().resolve("textures").resolve("chat_bubble").resolve("maid_emoji");
        JsonArray entries = new JsonArray();
        List<String> names = imageNames(directory);
        if (names.isEmpty()) {
            gen.warn("表情目录为空或不存在：" + directory);
        }
        int index = 0;
        for (String name : names) {
            int glyph = FIRST_GLYPH + index;
            if (glyph > LAST_GLYPH) {
                gen.warn("表情数量超过私用区容量，已忽略：" + name);
                break;
            }
            Size size = parseSize(name);
            JsonObject entry = new JsonObject();
            entry.addProperty("glyph", String.valueOf((char) glyph));
            entry.addProperty("file", ContentPackGenerator.NS + ":chat_bubble/maid_emoji/" + name);
            entry.addProperty("width", size.width());
            entry.addProperty("height", size.height());
            entry.addProperty("weight", DEFAULT_WEIGHT);
            entries.add(entry);
            index++;
        }
        JsonObject root = new JsonObject();
        root.add("emoji", entries);
        gen.writeConfig("maid_emoji.yml", root);
    }

    /** 按文件名稳定排序；只收 png/gif 普通文件。 */
    private static List<String> imageNames(Path directory) throws IOException {
        if (!Files.isDirectory(directory)) {
            return List.of();
        }
        List<String> names = new ArrayList<>();
        try (Stream<Path> entries = Files.list(directory)) {
            entries.filter(Files::isRegularFile)
                    .map(Path::getFileName)
                    .map(Path::toString)
                    .filter(EmojiTable::isImage)
                    .sorted(Comparator.comparing((String name) -> name.toLowerCase(Locale.ROOT))
                            .thenComparing(Comparator.naturalOrder()))
                    .forEach(names::add);
        }
        return names;
    }

    private static boolean isImage(String name) {
        return name.endsWith(".png") || name.endsWith(".gif");
    }

    private static Size parseSize(String name) {
        Matcher matcher = SIZE_PATTERN.matcher(name);
        if (!matcher.matches()) {
            return new Size(DEFAULT_SIZE, DEFAULT_SIZE);
        }
        try {
            return new Size(clamp(Integer.parseInt(matcher.group(1))),
                    clamp(Integer.parseInt(matcher.group(2))));
        } catch (NumberFormatException ex) {
            // 文件名里的数字溢出 Integer：按缺省尺寸固化成配置，生成不因此中断。
            return new Size(DEFAULT_SIZE, DEFAULT_SIZE);
        }
    }

    private static int clamp(int value) {
        return Math.max(MIN_SIZE, Math.min(MAX_SIZE, value));
    }

    private record Size(int width, int height) {
    }
}
