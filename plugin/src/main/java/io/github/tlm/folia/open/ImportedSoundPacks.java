package io.github.tlm.folia.open;

import com.google.gson.JsonArray;
import com.google.gson.JsonObject;
import com.google.gson.JsonParser;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.FileSystems;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.TreeMap;
import java.util.logging.Logger;
import java.util.regex.Pattern;

import static java.nio.file.LinkOption.NOFOLLOW_LINKS;

/** 读取模组的 {@code assets/<命名空间>/maid_sound.json} 与声音变体。ZIP 内资源只读。 */
final class ImportedSoundPacks {
    static final String NAMESPACE = "maidtales_voices";
    static final int MAX_CLIP = 16 * 1024 * 1024;
    private static final int MAX_METADATA = 1024 * 1024;
    private static final Pattern FILE = Pattern.compile("([a-z_]+)\\d*\\.ogg");
    private static final Map<String, Set<String>> EVENTS = Map.of(
            "mode", Set.of("idle", "attack", "range_attack", "danmaku_attack", "farm", "feed", "shears",
                    "milk", "torch", "feed_animal", "extinguishing", "snow", "break", "furnace", "brewing"),
            "ai", Set.of("find_target", "hurt", "hurt_fire", "hurt_player", "tamed", "item_get", "death",
                    "game_win", "game_lost"),
            "environment", Set.of("cold", "hot", "rain", "snow", "morning", "night"),
            "other", Set.of("credit"));

    private record Pack(String name, Map<String, List<String>> variants) {}

    /** 暂存写入失败时停止发布，保留当前索引。 */
    private static final class StagingFailure extends Exception {
        StagingFailure(IOException cause) {
            super(cause);
        }
    }

    private final Logger log;
    private final Set<String> disabled;
    private final Path staging;
    private final Set<String> discovered = new HashSet<>();
    private final Map<String, Pack> enabled = new TreeMap<>();

    private ImportedSoundPacks(Logger log, Set<String> disabled, Path staging) {
        this.log = log;
        this.disabled = disabled;
        this.staging = staging;
    }

    static Set<String> install(Path data, Path content, Path runtime, Set<String> disabled, Logger log) throws IOException {
        Path sources = Files.createDirectories(data.resolve("sound-packs"));
        if (!Files.isDirectory(sources, NOFOLLOW_LINKS)) throw new IOException("Invalid sound-packs directory");
        Path staging = Files.createTempDirectory(data, ".voice-import-");
        try {
            var loader = new ImportedSoundPacks(log, disabled, staging);
            for (Path source : children(sources)) {
                if (Files.isDirectory(source, NOFOLLOW_LINKS)) {
                    loader.scan(source.getFileName().toString().equals("assets") ? source : source.resolve("assets"));
                } else if (Files.isRegularFile(source, NOFOLLOW_LINKS)
                        && source.getFileName().toString().toLowerCase(Locale.ROOT).endsWith(".zip")) {
                    try (var zip = FileSystems.newFileSystem(source)) {
                        loader.scan(zip.getPath("/assets"));
                    } catch (IOException | RuntimeException error) {
                        log.warning("[音效] 跳过无法读取的 ZIP " + source.getFileName() + " " + error);
                    }
                }
            }
            loader.publish(content, runtime);
            PackSettings.writeApplied(runtime, PackSettings.Kind.SOUND, disabled);
            try {
                VoiceAssets.retireLegacy(content, runtime);
            } catch (IOException error) {
                log.warning("[音效] 已发布新声音包，保留无法安全清理的旧资源：" + error.getMessage());
            }
            if (!loader.enabled.isEmpty()) log.info("[音效] 已导入 " + loader.enabled.size() + " 个声音包");
            var choices = new HashSet<>(SoundAssetFilter.DIRECTORIES.keySet());
            choices.addAll(loader.enabled.keySet());
            loader.discovered.stream().filter(disabled::contains).forEach(choices::add);
            return Set.copyOf(choices);
        } catch (StagingFailure failure) {
            throw new IOException("Cannot stage imported voice clips", failure.getCause());
        } finally {
            for (Path file : children(staging)) Files.deleteIfExists(file);
            Files.deleteIfExists(staging);
        }
    }

    private static List<Path> children(Path directory) throws IOException {
        if (!Files.isDirectory(directory, NOFOLLOW_LINKS)) return List.of();
        try (var stream = Files.list(directory)) {
            return stream.sorted().toList();
        }
    }

    private void scan(Path assets) throws IOException, StagingFailure {
        for (Path folder : children(assets)) {
            if (!Files.isDirectory(folder, NOFOLLOW_LINKS)) continue;
            Path metadata = folder.resolve("maid_sound.json");
            if (!Files.isRegularFile(metadata, NOFOLLOW_LINKS)) continue;
            String id = folder.getFileName().toString();
            if (!PackSettings.validSoundId(id) || "touhou_little_maid".equals(id)
                    || SoundAssetFilter.DIRECTORIES.containsKey(id)) {
                log.warning("[音效] 跳过内置或无效命名空间 " + id);
                continue;
            }
            if (!discovered.add(id)) {
                enabled.remove(id);
                log.warning("[音效] 多个来源使用同一命名空间，跳过 " + id);
                continue;
            }
            if (disabled.contains(id)) continue;
            try {
                var value = json(metadata).get("pack_name");
                if (value == null || !value.isJsonPrimitive() || !value.getAsJsonPrimitive().isString()) {
                    throw new IOException("Missing pack_name");
                }
                String name = name(folder, value.getAsString(), id);
                if (name.length() > 128 || name.chars().anyMatch(Character::isISOControl)) name = id;
                Map<String, List<String>> variants = readAudio(folder);
                if (variants.isEmpty()) throw new IOException("No supported OGG variants");
                enabled.put(id, new Pack(name, variants));
            } catch (IOException | RuntimeException error) {
                log.warning("[音效] 跳过声音包 " + id + " " + error);
            }
        }
    }

    private static JsonObject json(Path file) throws IOException {
        return JsonParser.parseString(new String(read(file, MAX_METADATA), StandardCharsets.UTF_8)).getAsJsonObject();
    }

    private static String name(Path folder, String name, String id) throws IOException {
        if (!name.startsWith("{") || !name.endsWith("}")) return name.isBlank() ? id : name;
        Path lang = folder.resolve("lang");
        if (Files.isDirectory(lang, NOFOLLOW_LINKS)) {
            for (String locale : List.of("zh_cn", "en_us")) {
                Path file = lang.resolve(locale + ".json");
                if (Files.isRegularFile(file, NOFOLLOW_LINKS)) {
                    var text = json(file).get(name.substring(1, name.length() - 1));
                    if (text != null && text.isJsonPrimitive() && !text.getAsString().isBlank()) return text.getAsString();
                }
            }
        }
        return id;
    }

    private Map<String, List<String>> readAudio(Path folder) throws IOException, StagingFailure {
        var variants = new TreeMap<String, List<String>>();
        if (!Files.isDirectory(folder.resolve("sounds"), NOFOLLOW_LINKS)) return variants;
        Path sounds = folder.resolve("sounds/maid");
        if (!Files.isDirectory(sounds, NOFOLLOW_LINKS)) return variants;
        long remaining = 256L * 1024 * 1024;
        for (var group : EVENTS.entrySet()) {
            for (Path file : children(sounds.resolve(group.getKey()))) {
                var match = FILE.matcher(file.getFileName().toString());
                if (!match.matches() || !group.getValue().contains(match.group(1))
                        || !Files.isRegularFile(file, NOFOLLOW_LINKS)) continue;
                byte[] bytes = read(file, MAX_CLIP);
                remaining -= bytes.length;
                if (remaining < 0) throw new IOException("Sound pack exceeds 256 MiB");
                if (!vorbis(bytes)) throw new IOException("Expected Ogg Vorbis: " + file.getFileName());
                String hash = VoiceAssets.hash(bytes);
                Path staged = staging.resolve(hash + ".ogg");
                if (!Files.exists(staged, NOFOLLOW_LINKS)) {
                    try {
                        Files.write(staged, bytes, java.nio.file.StandardOpenOption.CREATE_NEW);
                    } catch (IOException error) {
                        throw new StagingFailure(error);
                    }
                }
                String event = "maid." + (group.getKey().equals("other") ? "" : group.getKey() + ".") + match.group(1);
                variants.computeIfAbsent(event, ignored -> new ArrayList<>()).add(hash);
            }
        }
        // 模组会在目标事件已有专用声音时也追加对应的通用声音。
        for (String mode : EVENTS.get("mode")) {
            switch (mode) {
                case "attack", "idle" -> { }
                case "range_attack", "danmaku_attack" -> reuse(variants, "maid.mode.attack", "maid.mode." + mode);
                default -> reuse(variants, "maid.mode.idle", "maid.mode." + mode);
            }
        }
        reuse(variants, "maid.ai.hurt", "maid.ai.hurt_fire");
        return variants;
    }

    private static void reuse(Map<String, List<String>> variants, String from, String to) {
        if (variants.containsKey(from)) variants.computeIfAbsent(to, ignored -> new ArrayList<>()).addAll(variants.get(from));
    }

    private static byte[] read(Path file, int limit) throws IOException {
        try (var stream = Files.newInputStream(file)) {
            byte[] bytes = stream.readNBytes(limit + 1);
            if (bytes.length > limit) throw new IOException("Oversized file: " + file.getFileName());
            return bytes;
        }
    }

    private static boolean vorbis(byte[] bytes) {
        if (bytes.length < 35 || bytes[0] != 'O' || bytes[1] != 'g' || bytes[2] != 'g' || bytes[3] != 'S') return false;
        int packet = 27 + Byte.toUnsignedInt(bytes[26]);
        return packet + 7 <= bytes.length && bytes[packet] == 1
                && "vorbis".equals(new String(bytes, packet + 1, 6, StandardCharsets.US_ASCII));
    }

    private void publish(Path content, Path runtime) throws IOException {
        var manifest = new JsonObject();
        var index = new JsonObject();
        var clips = new HashSet<String>();
        enabled.forEach((id, pack) -> {
            var entry = new JsonObject();
            var events = new JsonObject();
            pack.variants.forEach((event, files) -> {
                String key = id + "/" + event;
                events.addProperty(event, NAMESPACE + ":" + key);
                var definition = new JsonObject();
                definition.addProperty("category", "neutral");
                definition.addProperty("subtitle", "subtitle.touhou_little_maid."
                        + (event.equals("maid.credit") ? "other.credit" : event));
                var sounds = new JsonArray();
                for (String hash : files) {
                    sounds.add(NAMESPACE + ":clip/" + hash);
                    clips.add(hash);
                }
                definition.add("sounds", sounds);
                index.add(key, definition);
            });
            entry.addProperty("name", pack.name);
            entry.add("events", events);
            manifest.add(id, entry);
        });
        VoiceAssets.publish(content, runtime, staging, clips, index.toString(), manifest.toString());
    }
}
