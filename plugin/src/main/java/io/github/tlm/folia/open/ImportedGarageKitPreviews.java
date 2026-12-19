package io.github.tlm.folia.open;

import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import io.github.tlm.folia.open.GarageKitAssets.Preview;
import io.github.tlm.folia.open.preview.GarageKitIcons;
import io.github.tlm.folia.open.preview.GarageKitIcons.Previews;

import java.io.IOException;
import java.nio.ByteBuffer;
import java.nio.file.Files;
import java.nio.file.LinkOption;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.util.Arrays;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.Set;
import java.util.logging.Logger;

/** 派生资产以内容摘要命名。先写 PNG 和物品模型，再发布两套选择器，最后清理失效的引用。 */
final class ImportedGarageKitPreviews {
    record Result(int cached, int rendered, int failed) {}
    private static final String PREFIX = "imported/";
    private final Path data, root, models, cache;
    private final Logger logger;

    ImportedGarageKitPreviews(Path folder, Logger logger) {
        data = folder.toAbsolutePath().normalize();
        Path plugins = data.getParent();
        root = plugins.resolve("CraftEngine/resources/touhou_little_maid").resolve(GarageKitAssets.ASSETS);
        models = plugins.resolve("BetterModel/models/touhou_little_maid");
        cache = data.resolve("garage-kit-cache");
        this.logger = logger;
    }

    synchronized Result refresh(Map<String, String> sources) throws IOException {
        Set<String> disabled = PackSettings.applied(data.resolve("runtime"), PackSettings.Kind.MODEL);
        Path base = models.resolve("tlm_block_garage_kit.bbmodel");
        Map<String, String> active = new LinkedHashMap<>();
        int cached = 0, rendered = 0, failed = 0;
        for (var source : sources.entrySet()) {
            String id = source.getKey();
            try {
                JsonObject entry = JsonParser.parseString(source.getValue()).getAsJsonObject();
                String key = entry.get("key").getAsString();
                if (!id.matches("[a-z0-9._-]+:[a-z0-9_]+") || !key.equals("tlm_maid_" + id.replace(":", "__"))) {
                    throw new IOException("Invalid model ID or key");
                }
                String namespace = id.substring(0, id.indexOf(':'));
                if (disabled.contains(namespace)) continue;
                if (namespace.equals(".") || namespace.equals("..")) throw new IOException("Invalid namespace");
                boolean single = namespace.equals("geckolib");
                Path dir = single ? models : models.resolve("imported").resolve(namespace);
                Path file = dir.resolve(entry.get("preview_path").getAsString()).normalize();
                if (!file.startsWith(dir) || !file.getFileName().toString().equals(key + ".bbmodel")
                        || !dir.toRealPath().startsWith(models.toRealPath())
                        || (single && !dir.equals(file.getParent()))) throw new IOException("Invalid model path");
                Path sidecars = single ? data.getParent().resolve("MaidTales/runtime/gecko") : dir.resolve(".gecko");
                Path gecko = sidecars.resolve(key + ".json");
                if (Files.exists(gecko) && !gecko.toRealPath().startsWith(
                        single ? data.getParent().resolve("MaidTales").toRealPath() : dir.toRealPath())) {
                    throw new IOException("Invalid Gecko sidecar path");
                }
                String fingerprint = GarageKitIcons.fingerprint(file, base, entry, gecko, dir);
                Path record = cache.resolve(fingerprint + ".cache");
                Previews images = readCache(record);
                if (images == null) {
                    images = GarageKitIcons.renderPreviews(file, base, entry, gecko, dir);
                    if (!fingerprint.equals(GarageKitIcons.fingerprint(file, base, entry, gecko, dir))) {
                        throw new IOException("Preview input changed during rendering");
                    }
                    writeBytes(record, encode(images));
                    rendered++;
                } else {
                    cached++;
                }
                String resource = PREFIX + fingerprint;
                for (Preview preview : Preview.values()) {
                    byte[] png = switch (preview) {
                        case GARAGE -> images.garage();
                        case MAID -> images.maid();
                    };
                    writeBytes(preview.texture(root, resource), png);
                    preview.define(root, resource);
                }
                active.put(id, resource);
            } catch (RuntimeException | IOException error) {
                failed++;
                logger.warning("[模型] " + id + " 预览生成失败，保留模型并使用默认图标。" + error.getMessage());
            }
        }
        GarageKitAssets.publish(root, active);
        Set<String> kept = Set.copyOf(active.values());
        for (Preview preview : Preview.values()) {
            prune(root.resolve("models").resolve(preview.directory + PREFIX), ".json", kept);
            prune(root.resolve("textures").resolve(preview.directory + PREFIX), ".png", kept);
        }
        return new Result(cached, rendered, failed);
    }

    // 同一份校验和覆盖长度和两张 PNG，避免部分命中。旧的单图缓存以 PNG 签名开头，长度校验会拒绝它。
    private static byte[] encode(Previews images) {
        byte[] payload = ByteBuffer.allocate(4 + images.garage().length + images.maid().length)
                .putInt(images.garage().length).put(images.garage()).put(images.maid()).array();
        return ByteBuffer.allocate(32 + payload.length).put(digest(payload)).put(payload).array();
    }

    private static Previews readCache(Path file) throws IOException {
        if (!Files.isRegularFile(file, LinkOption.NOFOLLOW_LINKS) || Files.size(file) > 65536) return null;
        byte[] bytes = Files.readAllBytes(file);
        if (bytes.length <= 36) return null;
        int length = ByteBuffer.wrap(bytes).getInt(32);
        if (length <= 0 || length >= bytes.length - 36) return null;
        byte[] payload = Arrays.copyOfRange(bytes, 32, bytes.length);
        if (!Arrays.equals(digest(payload), Arrays.copyOf(bytes, 32))) return null;
        return new Previews(Arrays.copyOfRange(bytes, 36, 36 + length),
                Arrays.copyOfRange(bytes, 36 + length, bytes.length));
    }

    private static byte[] digest(byte[] data) {
        try {
            return MessageDigest.getInstance("SHA-256").digest(data);
        } catch (NoSuchAlgorithmException e) {
            throw new AssertionError(e);
        }
    }

    private static void writeBytes(Path file, byte[] content) throws IOException {
        if (Files.isRegularFile(file, LinkOption.NOFOLLOW_LINKS) && Files.size(file) == content.length
                && Arrays.equals(Files.readAllBytes(file), content)) return;
        Files.createDirectories(file.getParent());
        Path temp = Files.createTempFile(file.getParent(), ".garage-", ".tmp");
        try {
            Files.write(temp, content);
            Files.move(temp, file, StandardCopyOption.ATOMIC_MOVE, StandardCopyOption.REPLACE_EXISTING);
        } finally {
            Files.deleteIfExists(temp);
        }
    }

    private static void prune(Path directory, String extension, Set<String> kept) throws IOException {
        if (!Files.isDirectory(directory, LinkOption.NOFOLLOW_LINKS)) return;
        try (var files = Files.list(directory)) {
            for (Path file : files.toList()) {
                String name = file.getFileName().toString();
                if (name.endsWith(extension) && name.length() == 64 + extension.length()
                        && name.substring(0, 64).matches("[0-9a-f]{64}")
                        && !kept.contains(PREFIX + name.substring(0, 64))
                        && Files.isRegularFile(file, LinkOption.NOFOLLOW_LINKS)) Files.deleteIfExists(file);
            }
        }
    }
}
