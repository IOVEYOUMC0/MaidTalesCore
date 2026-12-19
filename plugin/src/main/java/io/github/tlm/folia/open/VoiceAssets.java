package io.github.tlm.folia.open;

import com.google.gson.GsonBuilder;
import com.google.gson.JsonParser;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.util.HexFormat;
import java.util.Set;
import java.util.TreeSet;

import static java.nio.file.LinkOption.NOFOLLOW_LINKS;

/** 声音资产从原包派生。记录旧、新两代的文件摘要，启动中断时由下次扫描重新生成并回收。 */
final class VoiceAssets {
    private VoiceAssets() {}

    static String hash(byte[] bytes) {
        try {
            return HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256").digest(bytes));
        } catch (NoSuchAlgorithmException error) {
            throw new IllegalStateException(error);
        }
    }

    static void publish(Path content, Path runtime, Path staging, Set<String> clips, String index, String manifest)
            throws IOException {
        Path record = runtime.resolve("imported-sounds.files");
        Path published = runtime.resolve("imported-sounds.json");
        var owned = new TreeSet<String>();
        if (Files.exists(record, NOFOLLOW_LINKS)) {
            if (!Files.isRegularFile(record, NOFOLLOW_LINKS)) throw new IOException("Invalid voice asset record");
            for (String entry : Files.readAllLines(record)) {
                if (!entry.matches("[0-9a-f]{64}\\.(ogg|json)")) throw new IOException("Invalid voice receipt: " + entry);
                owned.add(entry);
            }
        }
        if (clips.isEmpty() && owned.isEmpty()) {
            write(published, manifest);
            return;
        }

        Path dir = content;
        for (String part : new String[]{"resourcepack", "assets", ImportedSoundPacks.NAMESPACE, "sounds", "clip"}) {
            dir = dir.resolve(part);
            if (!Files.exists(dir, NOFOLLOW_LINKS)) Files.createDirectory(dir);
            if (!Files.isDirectory(dir, NOFOLLOW_LINKS)) throw new IOException("Invalid voice asset directory: " + dir);
        }
        Path catalog = dir.getParent().getParent().resolve("sounds.json");
        String old = null;
        if (Files.exists(catalog, NOFOLLOW_LINKS)) {
            if (!Files.isRegularFile(catalog, NOFOLLOW_LINKS)) throw new IOException("Invalid voice index");
            old = Files.readString(catalog);
            if (!owned.contains(hash(old.getBytes(StandardCharsets.UTF_8)) + ".json")) {
                throw new IOException("Voice index already exists or has local edits: " + catalog);
            }
        }

        var next = new TreeSet<String>();
        if (!clips.isEmpty()) next.add(hash(index.getBytes(StandardCharsets.UTF_8)) + ".json");
        for (String digest : clips) {
            String file = digest + ".ogg";
            Path target = dir.resolve(file);
            if (Files.exists(target, NOFOLLOW_LINKS) && (!owned.contains(file)
                    || !Files.isRegularFile(target, NOFOLLOW_LINKS) || Files.mismatch(staging.resolve(file), target) != -1)) {
                throw new IOException("Voice clip already exists or has local edits: " + target);
            }
            next.add(file);
        }

        owned.addAll(next);
        write(record, String.join("\n", owned));
        for (String digest : clips) {
            String file = digest + ".ogg";
            Path target = dir.resolve(file);
            if (!Files.exists(target, NOFOLLOW_LINKS)) {
                Files.move(staging.resolve(file), target, StandardCopyOption.ATOMIC_MOVE);
            }
        }
        if (clips.isEmpty()) Files.deleteIfExists(catalog);
        else if (!index.equals(old)) PackSettings.write(catalog, index);
        try {
            write(published, manifest);
        } catch (IOException failure) {
            if (old == null) Files.deleteIfExists(catalog);
            else PackSettings.write(catalog, old);
            throw failure;
        }

        owned.removeAll(next);
        for (String stale : owned) {
            if (!stale.endsWith(".ogg")) continue;
            Path target = dir.resolve(stale);
            if (Files.isRegularFile(target, NOFOLLOW_LINKS) && Files.size(target) <= ImportedSoundPacks.MAX_CLIP
                    && stale.equals(hash(Files.readAllBytes(target)) + ".ogg")) Files.delete(target);
        }
        write(record, String.join("\n", next));
    }

    /** 只补新键和明确的旧默认文案，保留服主对同名键的自定义。 */
    static void mergeLanguage(Path bundled, Path installed, boolean gui) throws IOException {
        String file = bundled.getFileName().toString();
        if (!(file.equals("zh_cn.json") || file.equals("en_us.json"))
                || !Files.isRegularFile(installed, NOFOLLOW_LINKS)) return;
        boolean zh = file.equals("zh_cn.json");
        var current = JsonParser.parseString(Files.readString(installed)).getAsJsonObject();
        var source = JsonParser.parseString(Files.readString(bundled)).getAsJsonObject();
        boolean changed = false;
        for (var entry : source.entrySet()) {
            String key = entry.getKey();
            String old = null;
            if (gui) {
                old = switch (key) {
                    case "xiaomengmaid.gui.status.header" -> zh ? "小萌女仆（XiaoMengMaid）" : "XiaoMengMaid";
                    case "xiaomengmaid.gui.hub.title" -> zh ? "小萌女仆 · 主菜单" : "XiaoMengMaid · Main Menu";
                    case "xiaomengmaid.gui.help.title" -> zh ? "小萌女仆 · 帮助" : "XiaoMengMaid · Help";
                    case "xiaomengmaid.gui.compat.title" -> zh ? "小萌女仆 · 兼容性" : "XiaoMengMaid · Compatibility";
                    case "xiaomengmaid.gui.maid-config.sound-freq-desc" ->
                            zh ? "女仆播放语音与环境音的概率和音量" : "Maid voice and ambient sound frequency and volume";
                    case "xiaomengmaid.gui.sound.click" -> zh ? "点击切换" : "Click to switch";
                    default -> null;
                };
                if (old == null && !key.startsWith("xiaomengmaid.gui.sound.")
                        && !key.startsWith("xiaomengmaid.gui.status.compat.vd-")
                        && !key.equals("xiaomengmaid.gui.hub.compat-details")) continue;
            } else if (!key.startsWith("subtitle.touhou_little_maid.maid.peco.")) continue;
            if (!current.has(key) || (old != null && current.get(key).isJsonPrimitive()
                    && old.equals(current.get(key).getAsString()))) {
                current.add(key, entry.getValue());
                changed = true;
            }
        }
        if (changed) PackSettings.write(installed,
                new GsonBuilder().disableHtmlEscaping().setPrettyPrinting().create().toJson(current) + "\n");
    }

    private static void write(Path file, String value) throws IOException {
        if (Files.exists(file, NOFOLLOW_LINKS)) {
            if (!Files.isRegularFile(file, NOFOLLOW_LINKS)) throw new IOException("Invalid voice asset file: " + file);
            if (value.equals(Files.readString(file))) return;
        }
        PackSettings.write(file, value);
    }
}
