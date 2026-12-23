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
import java.util.stream.Stream;

/**
 * 把气泡边框与表情登记成 CraftEngine {@code image}（{@code configuration/bubble_images.yml}）。
 *
 * <p>边框三块与表情贴图全部来自资源包；CE 负责分配字模并生成字体，服务端与玩家都可以用
 * {@code <image:touhou_little_maid:emoji_01>} / {@code <image:touhou_little_maid:bubble_left>} 引用。
 * 与 {@code maid_emoji.yml + font/maid_emoji.json} 的老字体方案并存，插件优先用 CE image。</p>
 */
final class BubbleImageTable {

    private static final String NS = ContentPackGenerator.NS;
    private static final int BUBBLE_HEIGHT = 16;
    private static final int BUBBLE_FRAME_HEIGHT = 36;
    private static final int DIALOGUE_FRAME_HEIGHT = 24;
    private static final int BUBBLE_ASCENT = 8;
    private static final String EMOJI_DIR = "chat_bubble/maid_emoji";

    private BubbleImageTable() {
    }

    static void write(ContentPackGenerator gen) throws IOException {
        JsonObject images = new JsonObject();
        // Single contiguous frame avoids CE font advance rounding seams between left/middle/right pieces.
        add(images, "bubble_frame", NS + ":font/bubble_frame.png", BUBBLE_FRAME_HEIGHT, BUBBLE_ASCENT);

        Path directory = gen.assets().resolve("textures").resolve(EMOJI_DIR);
        List<String> names = imageNames(directory);
        if (names.isEmpty()) {
            gen.warn("表情目录为空或不存在，bubble_images.yml 只有边框：" + directory);
        }
        for (String name : names) {
            String id = "emoji_" + stemIndex(name);
            if (images.has(NS + ":" + id)) {
                continue;
            }
            add(images, id, NS + ":" + EMOJI_DIR + "/" + name, BUBBLE_HEIGHT, BUBBLE_ASCENT);
        }
        JsonObject root = new JsonObject();
        root.add("images", images);
        gen.writeConfig("bubble_images.yml", root);

        // 单列一个配置文件，同版本安装也能补齐切片，不改写服主的表情配置。
        JsonObject slices = new JsonObject();
        JsonObject frame = new JsonObject();
        frame.addProperty("file", NS + ":font/bubble_frame.png");
        frame.addProperty("grid-size", "1,6");
        frame.addProperty("height", DIALOGUE_FRAME_HEIGHT);
        frame.addProperty("ascent", BUBBLE_ASCENT);
        frame.addProperty("font", "maidtales:bubble_dialogue");
        slices.add("maidtales:bubble_dialogue_slices", frame);
        JsonObject dialogue = new JsonObject();
        dialogue.add("images", slices);
        gen.writeConfig("bubble_slices.yml", dialogue);
    }

    private static void add(JsonObject images, String id, String file, int height, int ascent) {
        JsonObject image = new JsonObject();
        image.addProperty("file", file);
        image.addProperty("height", height);
        image.addProperty("ascent", ascent);
        image.addProperty("font", NS + ":custom");
        images.add(NS + ":" + id, image);
    }

    /** emoji_01.png / emoji_20-24x24.png 都映射成 emoji_01 / emoji_20，保证 id 稳定。 */
    private static String stemIndex(String name) {
        String base = name.toLowerCase(Locale.ROOT);
        int dot = base.lastIndexOf('.');
        if (dot >= 0) {
            base = base.substring(0, dot);
        }
        int dash = base.indexOf('-');
        if (dash >= 0) {
            base = base.substring(0, dash);
        }
        return base.startsWith("emoji_") ? base.substring("emoji_".length()) : base;
    }

    private static List<String> imageNames(Path directory) throws IOException {
        if (!Files.isDirectory(directory)) {
            return List.of();
        }
        List<String> names = new ArrayList<>();
        try (Stream<Path> entries = Files.list(directory)) {
            entries.filter(Files::isRegularFile)
                    .map(Path::getFileName)
                    .map(Path::toString)
                    .filter(name -> name.endsWith(".png") || name.endsWith(".gif"))
                    .sorted(Comparator.comparing((String name) -> name.toLowerCase(Locale.ROOT))
                            .thenComparing(Comparator.naturalOrder()))
                    .forEach(names::add);
        }
        return names;
    }
}
