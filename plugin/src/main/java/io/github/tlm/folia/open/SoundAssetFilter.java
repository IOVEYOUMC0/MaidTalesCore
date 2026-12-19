package io.github.tlm.folia.open;

import com.google.gson.GsonBuilder;
import com.google.gson.JsonArray;
import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import com.google.gson.JsonParser;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.LinkOption;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.util.Map;
import java.util.Set;
import java.util.stream.Stream;

final class SoundAssetFilter {

    static final Map<String, String> DIRECTORIES = Map.of("default", "maid", "littlemaid_peco", "maid_peco");
    private static final String ROOT = "resourcepack/assets/touhou_little_maid/";
    private static final String SOUND_PREFIX = "touhou_little_maid:";
    private static final String EMPTY_SOUND = "maid/empty.ogg";
    private static final com.google.gson.Gson JSON = new GsonBuilder().setPrettyPrinting().disableHtmlEscaping().create();

    private SoundAssetFilter() {
    }

    static boolean excluded(String relative, Set<String> disabled) {
        return relative.startsWith(ROOT + "sounds/")
                && mutedFile(relative.substring((ROOT + "sounds/").length()), disabled);
    }

    private static boolean mutedFile(String file, Set<String> disabled) {
        return file.endsWith(".ogg") && !EMPTY_SOUND.equals(file)
                && DIRECTORIES.entrySet().stream().anyMatch(pack ->
                        disabled.contains(pack.getKey()) && file.startsWith(pack.getValue() + "/"));
    }

    static void moveAudio(Path content, Path parked, Set<String> disabled) throws IOException {
        Path sounds = content.resolve(ROOT).resolve("sounds");
        for (var pack : DIRECTORIES.entrySet()) {
            boolean park = disabled.contains(pack.getKey());
            Path active = sounds.resolve(pack.getValue());
            Path backup = parked.resolve(pack.getValue());
            Path from = park ? active : backup;
            Path to = park ? backup : active;
            if (!Files.isDirectory(from, LinkOption.NOFOLLOW_LINKS)) {
                continue;
            }
            try (Stream<Path> files = Files.walk(from)) {
                for (Path file : files.filter(path -> Files.isRegularFile(path, LinkOption.NOFOLLOW_LINKS)).toList()) {
                    Path relative = from.relativize(file);
                    var fileName = pack.getValue() + "/" + relative.toString().replace('\\', '/');
                    if (!mutedFile(fileName, Set.of(pack.getKey()))) {
                        continue;
                    }
                    Path destination = to.resolve(relative);
                    if (park || !Files.exists(destination, LinkOption.NOFOLLOW_LINKS)) {
                        Files.createDirectories(destination.getParent());
                        Files.move(file, destination, StandardCopyOption.REPLACE_EXISTING);
                    }
                }
            }
        }
    }

    static void updateIndex(Path content, Path parked, Set<String> disabled, JsonObject bundled) throws IOException {
        Path index = content.resolve(ROOT).resolve("sounds.json");
        Path journal = parked.resolve("variants.json");
        if (!Files.isRegularFile(index)) {
            throw new IOException("Missing " + index);
        }
        JsonObject current = read(index);
        JsonObject saved = read(journal);

        // Restore parked variants when re-enabling and retain any edits to the active event.
        for (var entry : saved.entrySet()) {
            JsonObject previous = entry.getValue().getAsJsonObject();
            for (JsonElement variant : previous.getAsJsonArray("sounds")) {
                if (!mutedVariant(variant, disabled)) {
                    addVariant(current, entry.getKey(), previous, variant);
                }
            }
        }
        // Install PECO events on servers with an older sounds.json of the same plugin version.
        for (var entry : bundled.entrySet()) {
            if (entry.getKey().startsWith("maid.peco.") && !current.has(entry.getKey()) && !saved.has(entry.getKey())) {
                current.add(entry.getKey(), entry.getValue().deepCopy());
            } else if (entry.getKey().startsWith("maid.peco.")
                    && current.get(entry.getKey()) instanceof JsonObject event && !event.has("subtitle")
                    && entry.getValue().getAsJsonObject().has("subtitle")) {
                event.add("subtitle", entry.getValue().getAsJsonObject().get("subtitle").deepCopy());
            }
        }

        JsonObject nextBackup = new JsonObject();
        // Retain the stored variants for packs already disabled. Files and the filtered index can be repaired after a partial startup.
        for (var entry : saved.entrySet()) {
            JsonObject previous = entry.getValue().getAsJsonObject();
            for (JsonElement variant : previous.getAsJsonArray("sounds")) {
                if (mutedVariant(variant, disabled)) {
                    addVariant(nextBackup, entry.getKey(), previous, variant);
                }
            }
        }
        current.entrySet().forEach(entry -> {
            if (!entry.getValue().isJsonObject()) {
                return;
            }
            JsonObject event = entry.getValue().getAsJsonObject();
            if (!(event.get("sounds") instanceof JsonArray variants)) {
                return;
            }
            JsonArray visible = new JsonArray();
            for (JsonElement variant : variants) {
                if (mutedVariant(variant, disabled)) {
                    addVariant(nextBackup, entry.getKey(), event, variant);
                    addVariant(saved, entry.getKey(), event, variant);
                } else {
                    visible.add(variant);
                }
            }
            event.add("sounds", visible);
        });
        writeIfChanged(journal, saved);
        writeIfChanged(index, current);
        writeIfChanged(journal, nextBackup);
    }

    private static boolean mutedVariant(JsonElement variant, Set<String> disabled) {
        JsonElement name = variant;
        if (variant instanceof JsonObject object) {
            if (object.has("type") && !"file".equals(object.get("type").getAsString())) {
                return false;
            }
            name = object.get("name");
        }
        if (name == null || !name.isJsonPrimitive() || !name.getAsString().startsWith(SOUND_PREFIX)) {
            return false;
        }
        return mutedFile(name.getAsString().substring(SOUND_PREFIX.length()) + ".ogg", disabled);
    }

    private static void addVariant(JsonObject index, String key, JsonObject metadata, JsonElement variant) {
        if (!index.has(key)) {
            JsonObject entry = metadata.deepCopy();
            entry.add("sounds", new JsonArray());
            index.add(key, entry);
        }
        JsonArray variants = index.getAsJsonObject(key).getAsJsonArray("sounds");
        if (!variants.contains(variant)) {
            variants.add(variant.deepCopy());
        }
    }

    private static JsonObject read(Path path) throws IOException {
        return Files.isRegularFile(path) ? JsonParser.parseString(Files.readString(path)).getAsJsonObject() : new JsonObject();
    }

    private static void writeIfChanged(Path path, JsonObject value) throws IOException {
        if (!value.equals(read(path))) {
            PackSettings.write(path, JSON.toJson(value) + "\n");
        }
    }
}
