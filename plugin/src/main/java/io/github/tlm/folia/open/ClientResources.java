package io.github.tlm.folia.open;

import com.google.gson.GsonBuilder;
import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import com.google.gson.JsonParseException;

import java.io.IOException;
import java.nio.file.DirectoryNotEmptyException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.logging.Logger;

import static java.nio.file.LinkOption.NOFOLLOW_LINKS;

/** 客户端语言和对话框资源，仅回收可确认的旧默认文件。 */
final class ClientResources {
    private static final String OLD = "xiaomengmaid.";
    private static final String CURRENT = "maidtales.";
    private static final String LEGACY_LANG = "resourcepack/assets/xiaomengmaid/lang";
    static final String GUI_LANG = "resourcepack/assets/maidtales/lang";
    private static final String SLICES = "configuration/bubble_slices.yml";
    private static final String LEGACY_SLICES = """
            images:
              touhou_little_maid:bubble_dialogue_slices:
                file: touhou_little_maid:font/bubble_frame.png
                grid-size: "1,6"
                height: 24
                ascent: 8
                font: touhou_little_maid:bubble_dialogue
            """;

    private ClientResources() {}

    static void retireDialoguePack(Path source, Path content) throws IOException {
        Path pack = content.resolveSibling("xiaomengmaid_dialogue");
        Path legacy = pack.resolve(SLICES);
        if (!regularFile(pack, legacy) || !regularFile(content, content.resolve(SLICES))
                || !regularFile(content, content.resolve("resourcepack/assets/touhou_little_maid/textures/font/bubble_frame.png"))
                || Files.mismatch(source.resolve(SLICES), content.resolve(SLICES)) != -1
                || !LEGACY_SLICES.equals(Files.readString(legacy).replace("\r\n", "\n"))) return;
        removeDefault(legacy);
    }

    /** 服主添加的语言没有内置默认值，只转换旧的女仆键，原文件保持不变。 */
    static void migrateExtraLanguages(Path source, Path content, Logger log) {
        Path directory = content.resolve(LEGACY_LANG);
        if (!realDirectory(content, directory)) return;
        try (var files = Files.newDirectoryStream(directory, "*.json")) {
            for (Path file : files) {
                String name = file.getFileName().toString();
                Path bundled = source.resolve(GUI_LANG).resolve(name);
                if (!name.matches("[a-z0-9_-]+\\.json") || Files.exists(bundled)
                        || !Files.isRegularFile(file, NOFOLLOW_LINKS)) continue;
                try {
                    installLanguage(bundled, content);
                } catch (IOException | JsonParseException | IllegalStateException error) {
                    log.warning("[资产] 保留未能迁移的自定义语言 " + name + " " + error.getMessage());
                }
            }
        } catch (IOException | java.nio.file.DirectoryIteratorException error) {
            log.warning("[资产] 无法读取旧版自定义语言目录 " + error.getMessage());
        }
    }

    static void installLanguage(Path bundled, Path content) throws IOException {
        String name = bundled.getFileName().toString();
        Path legacy = content.resolve(LEGACY_LANG).resolve(name);
        Path installed = content.resolve(GUI_LANG).resolve(name);
        boolean hasDefaults = Files.isRegularFile(bundled);
        JsonObject source = hasDefaults ? read(bundled) : new JsonObject();
        for (Path part = installed; !part.equals(content); part = part.getParent()) {
            if (Files.isSymbolicLink(part)) throw new IOException("Linked GUI language path: " + part);
        }
        JsonObject current = Files.exists(installed, NOFOLLOW_LINKS) ? read(installed) : new JsonObject();
        JsonObject previous = new JsonObject();
        boolean stock = false;
        if (regularFile(content, legacy)) {
            try {
                String text = Files.readString(legacy);
                for (var entry : JsonParser.parseString(text).getAsJsonObject().entrySet()) {
                    String key = entry.getKey();
                    if (key.startsWith(OLD)) {
                        previous.add(CURRENT + key.substring(OLD.length()), entry.getValue());
                    }
                }
                stock = hasDefaults && text.replace("\r\n", "\n").equals(Files.readString(bundled)
                        .replace("\r\n", "\n").replace("\"" + CURRENT, "\"" + OLD));
            } catch (JsonParseException | IllegalStateException | java.nio.charset.MalformedInputException ignored) {
                // 旧文件损坏时保持原状，新目录仍可安装默认翻译。
            }
        }
        merge(source, previous, current, installed, name.equals("zh_cn.json"));
        if (stock) removeDefault(legacy);
    }

    /** 新目录优先，旧目录只补缺失项。仅替换已知的历史默认文案。 */
    private static void merge(JsonObject source, JsonObject previous, JsonObject current, Path installed, boolean zh)
            throws IOException {
        boolean changed = false;
        for (var entry : previous.entrySet()) {
            if (!current.has(entry.getKey())) {
                current.add(entry.getKey(), entry.getValue());
                changed = true;
            }
        }
        for (var entry : source.entrySet()) {
            String key = entry.getKey();
            String old = switch (key) {
                case "maidtales.gui.config.modify-failed" ->
                        zh ? "修改失败：{error}" : "Modify failed: {error}";
                case "maidtales.gui.maid-config.supported" ->
                        zh ? "已支持：拾取、家、日程、模型、改名、饰品、坐下" : "Supported: pickup, home, schedule, model, rename, baubles, sitting";
                case "maidtales.gui.maid.unsupported-1" ->
                        zh ? "开关门、栅栏门、攀爬、声音频率、聊天气泡、" : "Doors, fence gates, climbing, sound frequency, chat bubbles,";
                case "maidtales.gui.maid.unsupported-2" ->
                        zh ? "拾取类型与背包功能均可在对应按钮中配置。" : "pickup type and backpack features are configured via their buttons.";
                case "maidtales.gui.maid-attack-list.click-hint" ->
                        zh ? "点击切换：默认 → 敌意 → 友好 → 默认" : "Click to cycle: Default → Hostile → Friendly → Default";
                case "maidtales.gui.status.header" ->
                        zh ? "小萌女仆（XiaoMengMaid）" : "XiaoMengMaid";
                case "maidtales.gui.hub.title" ->
                        zh ? "小萌女仆 · 主菜单" : "XiaoMengMaid · Main Menu";
                case "maidtales.gui.help.title" ->
                        zh ? "小萌女仆 · 帮助" : "XiaoMengMaid · Help";
                case "maidtales.gui.compat.title" ->
                        zh ? "小萌女仆 · 兼容性" : "XiaoMengMaid · Compatibility";
                case "maidtales.gui.maid-config.sound-freq-desc" ->
                        zh ? "女仆播放语音与环境音的概率和音量" : "Maid voice and ambient sound frequency and volume";
                case "maidtales.gui.sound.click" ->
                        zh ? "点击切换" : "Click to switch";
                default -> null;
            };
            if (!current.has(key) || (old != null && current.get(key).isJsonPrimitive()
                    && old.equals(current.get(key).getAsString()))) {
                current.add(key, entry.getValue());
                changed = true;
            }
        }
        if (changed) write(installed, current);
    }

    static void mergeSubtitles(Path bundled, Path installed) throws IOException {
        String name = bundled.getFileName().toString();
        if (!(name.equals("zh_cn.json") || name.equals("en_us.json"))
                || !Files.isRegularFile(installed, NOFOLLOW_LINKS)) return;
        JsonObject current = read(installed);
        boolean changed = false;
        for (var entry : read(bundled).entrySet()) {
            String key = entry.getKey();
            if ((key.startsWith("subtitle.touhou_little_maid.maid.peco.")
                    || key.equals("task.touhou_little_maid.steal_edible")
                    || key.equals("task.touhou_little_maid.steal_edible.desc")
                    || key.startsWith("tooltips.touhou_little_maid.wireless_io.status.")) && !current.has(key)) {
                current.add(key, entry.getValue());
                changed = true;
            }
        }
        if (changed) write(installed, current);
    }

    private static JsonObject read(Path path) throws IOException {
        return JsonParser.parseString(Files.readString(path)).getAsJsonObject();
    }

    private static void write(Path path, JsonObject data) throws IOException {
        PackSettings.write(path, new GsonBuilder().disableHtmlEscaping().setPrettyPrinting().create().toJson(data) + "\n");
    }

    private static boolean regularFile(Path root, Path file) {
        return realDirectory(root, file.getParent()) && Files.isRegularFile(file, NOFOLLOW_LINKS);
    }

    private static boolean realDirectory(Path root, Path directory) {
        for (Path dir = directory; dir != null && dir.startsWith(root); dir = dir.getParent()) {
            if (!Files.isDirectory(dir, NOFOLLOW_LINKS)) return false;
            if (dir.equals(root)) return true;
        }
        return false;
    }

    private static void removeDefault(Path file) throws IOException {
        Files.delete(file);
        try {
            Files.delete(file.getParent());
            Files.delete(file.getParent().getParent());
        } catch (DirectoryNotEmptyException ignored) {
            // 同目录下的其他文件由服主管理。
        }
    }
}
