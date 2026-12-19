package io.github.tlm.folia.open;

import com.google.gson.JsonArray;
import com.google.gson.JsonParser;
import org.bukkit.plugin.Plugin;

import java.io.IOException;
import java.io.InputStreamReader;
import java.io.Reader;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.LinkOption;
import java.nio.file.Path;
import java.util.LinkedHashSet;
import java.util.Set;
import java.util.stream.Stream;

final class ModelAssetFilter {

    private static final String DEFAULT_MODEL = "touhou_little_maid:hakurei_reimu";
    private static final String PACK_MANIFEST = ".tlm-pack.json";

    record Selection(Set<String> excludedFiles, JsonArray manifest) {
    }

    private ModelAssetFilter() {
    }

    private static JsonArray sourceManifest(Plugin plugin) throws IOException {
        try (var stream = plugin.getResource("runtime/tlm_models.json")) {
            if (stream == null) {
                throw new IOException("runtime/tlm_models.json");
            }
            return JsonParser.parseReader(new InputStreamReader(stream, StandardCharsets.UTF_8)).getAsJsonArray();
        }
    }

    static Path modelPath(Plugin plugin) {
        return plugin.getDataFolder().toPath().getParent().resolve("BetterModel/models/touhou_little_maid");
    }

    static Set<String> packIds(Plugin plugin, Set<String> configured) throws IOException {
        Set<String> ids = new java.util.TreeSet<>(configured);
        for (var element : sourceManifest(plugin)) {
            var entry = element.getAsJsonObject();
            if ("maid".equals(entry.get("kind").getAsString()) && entry.has("model_id")) {
                String id = entry.get("model_id").getAsString();
                ids.add(id.substring(0, id.indexOf(':')));
            }
        }
        Path data = plugin.getDataFolder().toPath();
        for (Path root : java.util.List.of(modelPath(plugin).resolve("imported"), data.resolve("disabled-models/imported"))) {
            if (Files.isDirectory(root)) {
                try (Stream<Path> dirs = Files.list(root)) {
                    dirs.filter(dir -> Files.isDirectory(dir, LinkOption.NOFOLLOW_LINKS))
                            .filter(dir -> Files.isRegularFile(dir.resolve(PACK_MANIFEST), LinkOption.NOFOLLOW_LINKS))
                            .map(dir -> dir.getFileName().toString())
                            .filter(PackSettings::validModelNamespace)
                            .forEach(ids::add);
                }
            }
        }
        return ids;
    }

    static Selection apply(Plugin plugin, Path models, Set<String> disabled) throws IOException {
        Path plugins = models.getParent().getParent().getParent();
        Path parked = plugin.getDataFolder().toPath().resolve("disabled-models");
        JsonArray source = sourceManifest(plugin);
        JsonArray visible = new JsonArray();
        Set<String> excluded = new LinkedHashSet<>();
        for (var element : source) {
            var entry = element.getAsJsonObject();
            if ("maid".equals(entry.get("kind").getAsString()) && entry.has("model_id")) {
                String id = entry.get("model_id").getAsString();
                if (!DEFAULT_MODEL.equals(id) && disabled.contains(id.substring(0, id.indexOf(':')))) {
                    excluded.add(entry.get("key").getAsString() + ".bbmodel");
                    continue;
                }
            }
            visible.add(element);
        }
        Path legacyManifest = plugins.resolve("MaidTales").resolve("imported_models.json");
        if (disabled.contains("geckolib") && Files.isRegularFile(legacyManifest)) {
            try (Reader reader = Files.newBufferedReader(legacyManifest, StandardCharsets.UTF_8)) {
                for (var element : JsonParser.parseReader(reader).getAsJsonArray()) {
                    if (element.isJsonObject() && element.getAsJsonObject().has("key")) {
                        String key = element.getAsJsonObject().get("key").getAsString();
                        if (key.matches("tlm_maid_geckolib__[a-z0-9_]+")) {
                            excluded.add(key + ".bbmodel");
                        }
                    }
                }
            } catch (RuntimeException error) {
                plugin.getLogger().warning("[资产] 无法读取单模型导入清单：" + error.getMessage());
            }
        }
        Path parkedModels = parked.resolve("bundled");
        for (String file : excluded) {
            Path active = models.resolve(file);
            Path backup = parkedModels.resolve(file);
            if (Files.isRegularFile(active, LinkOption.NOFOLLOW_LINKS)) {
                if (Files.exists(backup)) {
                    // The enabled copy may contain edits made after the previous restore.
                    Files.move(active, backup, java.nio.file.StandardCopyOption.REPLACE_EXISTING);
                } else {
                    move(active, backup);
                }
            }
        }
        if (Files.isDirectory(parkedModels)) {
            try (Stream<Path> files = Files.list(parkedModels)) {
                for (Path file : files.filter(path -> Files.isRegularFile(path, LinkOption.NOFOLLOW_LINKS)).toList()) {
                    if (!excluded.contains(file.getFileName().toString())) {
                        move(file, models.resolve(file.getFileName()));
                    }
                }
            }
        }
        movePackages(models.resolve("imported"), parked.resolve("imported"), disabled, true);
        movePackages(parked.resolve("imported"), models.resolve("imported"), disabled, false);
        return new Selection(Set.copyOf(excluded), visible);
    }

    private static void movePackages(Path from, Path to, Set<String> disabled, boolean park) throws IOException {
        if (!Files.isDirectory(from)) {
            return;
        }
        try (Stream<Path> dirs = Files.list(from)) {
            for (Path dir : dirs.filter(path -> Files.isDirectory(path, LinkOption.NOFOLLOW_LINKS)).toList()) {
                if (disabled.contains(dir.getFileName().toString()) == park
                        && Files.isRegularFile(dir.resolve(PACK_MANIFEST), LinkOption.NOFOLLOW_LINKS)) {
                    move(dir, to.resolve(dir.getFileName()));
                }
            }
        }
    }

    private static void move(Path source, Path destination) throws IOException {
        Files.createDirectories(destination.getParent());
        Files.move(source, destination);
    }
}
