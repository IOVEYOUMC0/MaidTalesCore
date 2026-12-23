package io.github.tlm.folia.open;

import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Set;
import java.util.logging.Logger;
import java.util.zip.ZipEntry;
import java.util.zip.ZipOutputStream;

import static org.junit.jupiter.api.Assertions.*;

final class ImportedSoundPacksTest {
    private static final Path AUDIO = Path.of("build/resources/main/content/resourcepack/assets/touhou_little_maid/sounds/maid/mode");
    @TempDir Path root;

    private Path entry(String id) {
        return root.resolve("sound-packs/directory/assets").resolve(id);
    }

    private Path manifest() {
        return root.resolve("runtime/imported-sounds.json");
    }

    private Path output() {
        return root.resolve("content/resourcepack/assets/maidtales_voices");
    }

    private JsonObject read(Path file) throws IOException {
        return JsonParser.parseString(Files.readString(file)).getAsJsonObject();
    }

    private Set<String> install(String... disabled) throws Exception {
        return ImportedSoundPacks.install(root, Files.createDirectories(root.resolve("content")),
                root.resolve("runtime"), Set.of(disabled), Logger.getAnonymousLogger());
    }

    private Path directory(String id) throws IOException {
        Path base = entry(id);
        Files.createDirectories(base.resolve("sounds/maid/mode"));
        Files.writeString(base.resolve("maid_sound.json"), "{\"pack_name\":\"{sound.name}\"}");
        Files.createDirectories(base.resolve("lang"));
        Files.writeString(base.resolve("lang/zh_cn.json"), "{\"sound.name\":\"测试包\"}");
        return Files.copy(AUDIO.resolve("idle1.ogg"), base.resolve("sounds/maid/mode/idle5.ogg"));
    }

    private Path archive(String id) throws IOException {
        Path path = Files.createDirectories(root.resolve("sound-packs")).resolve("my archive.zip");
        try (var out = new ZipOutputStream(Files.newOutputStream(path))) {
            out.putNextEntry(new ZipEntry("assets/" + id + "/maid_sound.json"));
            out.write("{\"pack_name\":\"Voice\"}".getBytes(java.nio.charset.StandardCharsets.UTF_8));
            out.closeEntry();
            for (String name : new String[]{"ai/hurt", "mode/attack", "mode/farm", "other/credit"}) {
                out.putNextEntry(new ZipEntry("assets/" + id + "/sounds/maid/" + name + ".ogg"));
                Files.copy(AUDIO.resolve("idle1.ogg"), out);
                out.closeEntry();
            }
        }
        return path;
    }

    private Path clip(String key) throws IOException {
        JsonObject index = read(output().resolve("sounds.json"));
        String id = index.getAsJsonObject(key).getAsJsonArray("sounds").get(0).getAsString();
        assertTrue(id.startsWith("maidtales_voices:clip/"));
        return output().resolve("sounds").resolve(id.substring(id.indexOf(':') + 1) + ".ogg");
    }

    @Test
    void importBothLayoutsReuseAndShareClips() throws Exception {
        Path source = directory("acme.a-b");
        Files.copy(AUDIO.resolve("idle2.ogg"), source.resolveSibling("farm7.ogg"));
        Files.copy(AUDIO.resolve("idle3.ogg"), source.resolveSibling("idleSuffix.ogg"));
        archive("other");
        assertEquals(Set.of("acme.a-b", "other", "default", "littlemaid_peco"), install());
        JsonObject data = read(manifest());
        assertEquals("测试包", data.getAsJsonObject("acme.a-b").get("name").getAsString());
        assertEquals("maidtales_voices:acme.a-b/maid.mode.idle",
                data.getAsJsonObject("acme.a-b").getAsJsonObject("events").get("maid.mode.idle").getAsString());
        var index = read(output().resolve("sounds.json"));
        assertEquals(2, index.getAsJsonObject("acme.a-b/maid.mode.farm").getAsJsonArray("sounds").size());
        assertEquals(1, index.getAsJsonObject("acme.a-b/maid.mode.idle").getAsJsonArray("sounds").size());
        assertEquals(clip("acme.a-b/maid.mode.idle"), clip("other/maid.mode.range_attack"));
        assertEquals(clip("other/maid.ai.hurt_fire"), clip("other/maid.credit"));
        assertEquals(-1, Files.mismatch(source, clip("other/maid.mode.danmaku_attack")));
        for (String key : index.keySet()) assertTrue(Files.isRegularFile(clip(key)));
    }

    private Path legacyInstall() throws IOException {
        Path source = directory("acme");
        Path old = output().resolveSibling("xiaomengmaid_voices");
        String digest = VoiceAssets.hash(Files.readAllBytes(source));
        Path clip = Files.copy(source, Files.createDirectories(old.resolve("sounds/clip")).resolve(digest + ".ogg"));
        Path index = Files.writeString(old.resolve("sounds.json"), """
                {"acme/maid.mode.idle":{"sounds":["xiaomengmaid_voices:clip/%s"]}}
                """.formatted(digest));
        Files.createDirectories(manifest().getParent());
        Files.writeString(manifest(), """
                {"acme":{"name":"Acme","events":{"maid.mode.idle":"xiaomengmaid_voices:acme/maid.mode.idle"}}}
                """);
        Files.writeString(manifest().resolveSibling("imported-sounds.files"),
                digest + ".ogg\n" + VoiceAssets.hash(Files.readAllBytes(index)) + ".json");
        return clip;
    }

    @Test
    void migratesLegacyNamespaceAfterSuccessfulPublicationOnly() throws Exception {
        Path old = legacyInstall();
        Path namespace = output().resolveSibling("xiaomengmaid_voices");
        Path receipt = manifest().resolveSibling("imported-sounds.files");
        Path conflict = Files.copy(old, Files.createDirectories(output().resolve("sounds/clip")).resolve(old.getFileName()));
        String original = Files.readString(manifest());
        assertThrows(IOException.class, this::install);
        assertEquals(original, Files.readString(manifest()));
        assertTrue(Files.exists(old));
        assertTrue(Files.exists(receipt));
        Files.delete(conflict);

        assertTrue(install().contains("acme"));
        assertEquals("maidtales_voices:acme/maid.mode.idle",
                read(manifest()).getAsJsonObject("acme").getAsJsonObject("events").get("maid.mode.idle").getAsString());
        assertEquals(-1, Files.mismatch(AUDIO.resolve("idle1.ogg"), clip("acme/maid.mode.idle")));
        assertFalse(Files.exists(namespace));
        assertFalse(Files.exists(receipt));
        String once = Files.readString(manifest());
        install();
        assertEquals(once, Files.readString(manifest()));
        assertTrue(Files.exists(clip("acme/maid.mode.idle")));
    }

    @Test
    void keepsEditedLegacyIndexAndItsAudio() throws Exception {
        Path old = legacyInstall();
        Path index = output().resolveSibling("xiaomengmaid_voices/sounds.json");
        Files.writeString(index, "{\"local\":{}}");
        install();
        assertEquals("{\"local\":{}}", Files.readString(index));
        assertTrue(Files.exists(old));
        assertTrue(Files.exists(clip("acme/maid.mode.idle")));
    }

    @Test
    void disabledDuringMigrationRetainsEditedAndUnmanagedClips() throws Exception {
        Path old = legacyInstall();
        Files.writeString(old, "edited");
        Path user = Files.writeString(old.resolveSibling("local.ogg"), "local");
        install("acme");
        assertEquals("edited", Files.readString(old));
        assertEquals("local", Files.readString(user));
        assertFalse(Files.exists(output().resolveSibling("xiaomengmaid_voices/sounds.json")));
        assertFalse(Files.exists(output()));
        assertTrue(read(manifest()).isEmpty());
    }

    @Test
    void replaceDisableReenableRemoveAndPreserveForeignFiles() throws Exception {
        Path source = directory("acme");
        Path zip = archive("extra");
        install();
        Path shared = clip("acme/maid.mode.idle");
        Files.write(source, Files.readAllBytes(AUDIO.resolve("idle2.ogg")));
        install();
        Path replacement = clip("acme/maid.mode.idle");
        assertNotEquals(shared, replacement);
        assertTrue(Files.exists(shared));
        assertTrue(install("acme").contains("acme"));
        assertFalse(Files.exists(replacement));
        assertTrue(Files.exists(source));
        assertFalse(read(manifest()).has("acme"));
        assertEquals(Set.of("acme"), PackSettings.applied(root.resolve("runtime"), PackSettings.Kind.SOUND));
        Files.delete(zip);
        assertFalse(install().contains("extra"));
        assertFalse(Files.exists(shared));
        assertTrue(Files.exists(replacement));
        Path user = Files.writeString(shared.resolveSibling("f".repeat(64) + ".ogg"), "user content");
        Files.delete(entry("acme").resolve("maid_sound.json"));
        install();
        assertFalse(Files.exists(replacement));
        assertTrue(read(manifest()).isEmpty());
        assertFalse(Files.exists(output().resolve("sounds.json")));
        assertEquals("user content", Files.readString(user));
    }

    @Test
    void duplicateIdsMalformedReservedAndBadZipAreIsolated() throws Exception {
        directory("good");
        directory("dup");
        archive("dup");
        directory("default");
        directory("touhou_little_maid");
        directory("littlemaid_peco");
        Files.writeString(directory("damaged"), "invalid");
        Files.writeString(root.resolve("sound-packs/bad.zip"), "invalid");
        assertEquals(Set.of("good", "default", "littlemaid_peco"), install());
        assertEquals(Set.of("good"), read(manifest()).keySet());
    }

    @Test
    void preserveEditedIndexAndRefuseToPublish() throws Exception {
        directory("demo");
        install();
        Path index = output().resolve("sounds.json");
        Files.writeString(index, "{\"user\":{}}");
        assertThrows(IOException.class, () -> install("demo"));
        assertEquals(Set.of(), PackSettings.applied(root.resolve("runtime"), PackSettings.Kind.SOUND));
        assertEquals("{\"user\":{}}", Files.readString(index));
        assertTrue(read(manifest()).has("demo"));
    }

    @Test
    void rejectedManifestRollsBackCatalogAndNextStartConverges() throws Exception {
        Path file = directory("demo");
        install();
        Path index = output().resolve("sounds.json");
        String original = Files.readString(index);
        Path old = clip("demo/maid.mode.idle");
        Files.write(file, Files.readAllBytes(AUDIO.resolve("idle3.ogg")));
        Files.delete(manifest());
        Files.createDirectory(manifest());
        assertThrows(IOException.class, this::install);
        assertEquals(original, Files.readString(index));
        assertTrue(Files.exists(old));
        Files.delete(manifest());
        install();
        assertEquals(-1, Files.mismatch(file, clip("demo/maid.mode.idle")));
        assertFalse(Files.exists(old));
        assertTrue(read(manifest()).has("demo"));
    }
}
