package io.github.tlm.folia.open;

import org.bukkit.configuration.InvalidConfigurationException;
import org.bukkit.configuration.file.YamlConfiguration;
import org.bukkit.plugin.Plugin;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.util.Locale;
import java.util.Set;
import java.util.TreeSet;
import java.util.stream.Collectors;

final class PackSettings {
    private static final String MODEL_NAMESPACE_PATTERN = "[a-z0-9._-]+";

    enum Kind {
        MODEL("disabled-packs", "disabled-model-packs.txt"),
        SOUND("disabled-sound-packs", "disabled-sound-packs.txt");

        final String key;
        final String appliedFile;

        Kind(String key, String appliedFile) {
            this.key = key;
            this.appliedFile = appliedFile;
        }
    }

    private PackSettings() {
    }

    static YamlConfiguration load(Plugin plugin) throws IOException, InvalidConfigurationException {
        Path file = path(plugin);
        if (!Files.exists(file)) {
            plugin.saveResource("model-assets.yml", false);
        }
        var config = new YamlConfiguration();
        config.load(file.toFile());
        return config;
    }

    static Set<String> disabled(YamlConfiguration config, Kind kind) {
        return config.getStringList(kind.key).stream()
                .map(id -> id.strip().toLowerCase(Locale.ROOT))
                .filter(id -> kind == Kind.MODEL ? validModelNamespace(id) : validSoundId(id))
                .collect(Collectors.toUnmodifiableSet());
    }

    static synchronized void setDisabled(Plugin plugin, Kind kind, String id, boolean disabled)
            throws IOException, InvalidConfigurationException {
        YamlConfiguration config = load(plugin);
        if (kind == Kind.MODEL && !validModelNamespace(id)) {
            throw new IllegalArgumentException("Invalid model namespace: " + id);
        }
        if (kind == Kind.SOUND && !validSoundId(id)) {
            throw new IllegalArgumentException("Invalid sound namespace: " + id);
        }
        // Preserve other list entries, including IDs belonging to packs that are currently unavailable.
        var entries = new java.util.ArrayList<>(config.getStringList(kind.key));
        entries.removeIf(value -> id.equalsIgnoreCase(value.strip()));
        if (disabled) {
            entries.add(id);
        }
        config.set(kind.key, entries);
        write(path(plugin), config.saveToString());
    }

    static Set<String> applied(Path runtime, Kind kind) throws IOException {
        Path file = runtime.resolve(kind.appliedFile);
        return Files.isRegularFile(file) ? Set.copyOf(Files.readAllLines(file)) : Set.of();
    }

    static void writeApplied(Path runtime, Kind kind, Set<String> disabled) throws IOException {
        write(runtime.resolve(kind.appliedFile), String.join("\n", new TreeSet<>(disabled)));
    }

    static void write(Path file, String text) throws IOException {
        Files.createDirectories(file.getParent());
        Path staged = Files.createTempFile(file.getParent(), ".tlm-pack-", ".tmp");
        try {
            Files.writeString(staged, text);
            Files.move(staged, file, StandardCopyOption.REPLACE_EXISTING, StandardCopyOption.ATOMIC_MOVE);
        } finally {
            Files.deleteIfExists(staged);
        }
    }

    private static Path path(Plugin plugin) {
        return plugin.getDataFolder().toPath().resolve("model-assets.yml");
    }

    static boolean validModelNamespace(String id) {
        return id != null && id.matches(MODEL_NAMESPACE_PATTERN);
    }

    static boolean validSoundId(String id) {
        return validModelNamespace(id) && !id.equals(".") && !id.equals("..");
    }
}
