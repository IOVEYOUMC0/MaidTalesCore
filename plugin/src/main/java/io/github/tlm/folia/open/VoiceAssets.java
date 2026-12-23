package io.github.tlm.folia.open;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.DirectoryNotEmptyException;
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

    private static Set<String> readReceipt(Path record) throws IOException {
        var owned = new TreeSet<String>();
        if (!Files.notExists(record, NOFOLLOW_LINKS)) {
            if (!Files.isRegularFile(record, NOFOLLOW_LINKS)) throw new IOException("Invalid voice asset record");
            for (String entry : Files.readAllLines(record)) {
                if (!entry.matches("[0-9a-f]{64}\\.(ogg|json)")) throw new IOException("Invalid voice receipt: " + entry);
                owned.add(entry);
            }
        }
        return owned;
    }

    private static Path clipDirectory(Path content, String namespace, boolean create) throws IOException {
        if (!Files.isDirectory(content, NOFOLLOW_LINKS)) throw new IOException("Invalid voice asset root: " + content);
        Path dir = content;
        for (String part : new String[]{"resourcepack", "assets", namespace, "sounds", "clip"}) {
            dir = dir.resolve(part);
            if (Files.notExists(dir, NOFOLLOW_LINKS)) {
                if (create) Files.createDirectory(dir);
            } else if (!Files.isDirectory(dir, NOFOLLOW_LINKS)) {
                throw new IOException("Invalid voice asset directory: " + dir);
            }
        }
        return dir;
    }

    static void publish(Path content, Path runtime, Path staging, Set<String> clips, String index, String manifest)
            throws IOException {
        // 同一音频在不同命名空间的摘要相同。旧回执不能作为覆盖或删除新目录文件的凭证。
        Path record = runtime.resolve(ImportedSoundPacks.NAMESPACE + ".files");
        Path published = runtime.resolve("imported-sounds.json");
        var owned = readReceipt(record);
        if (clips.isEmpty() && owned.isEmpty()) {
            write(published, manifest);
            return;
        }

        Path dir = clipDirectory(content, ImportedSoundPacks.NAMESPACE, true);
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
        removeClips(dir, owned);
        write(record, String.join("\n", next));
    }

    private static void removeClips(Path dir, Set<String> owned) throws IOException {
        for (String stale : owned) {
            if (!stale.endsWith(".ogg")) continue;
            Path target = dir.resolve(stale);
            if (Files.isRegularFile(target, NOFOLLOW_LINKS) && Files.size(target) <= ImportedSoundPacks.MAX_CLIP
                    && stale.equals(hash(Files.readAllBytes(target)) + ".ogg")) Files.delete(target);
        }
    }

    /** 新清单和停用选择均已落盘后才清理旧目录。保留手改索引及其可能引用的全部音频。 */
    static void retireLegacy(Path content, Path runtime) throws IOException {
        Path record = runtime.resolve("imported-sounds.files");
        if (Files.notExists(record, NOFOLLOW_LINKS)) return;
        var owned = readReceipt(record);
        if (!owned.isEmpty()) {
            Path dir = clipDirectory(content, "xiaomengmaid_voices", false);
            Path namespace = dir.getParent().getParent();
            Path catalog = namespace.resolve("sounds.json");
            if (!Files.notExists(catalog, NOFOLLOW_LINKS)) {
                if (!Files.isRegularFile(catalog, NOFOLLOW_LINKS)
                        || !owned.contains(hash(Files.readAllBytes(catalog)) + ".json")) {
                    throw new IOException("Unrecognized or edited voice index: " + catalog);
                }
                Files.delete(catalog);
            }
            removeClips(dir, owned);
            for (Path folder : new Path[]{dir, dir.getParent(), namespace}) {
                try {
                    Files.deleteIfExists(folder);
                } catch (DirectoryNotEmptyException ignored) {
                    break;
                }
            }
        }
        Files.deleteIfExists(record);
    }

    private static void write(Path file, String value) throws IOException {
        if (Files.exists(file, NOFOLLOW_LINKS)) {
            if (!Files.isRegularFile(file, NOFOLLOW_LINKS)) throw new IOException("Invalid voice asset file: " + file);
            if (value.equals(Files.readString(file))) return;
        }
        PackSettings.write(file, value);
    }
}
