package io.github.tlm.folia.open;

import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;

import static org.junit.jupiter.api.Assertions.*;

final class ClientResourcesTest {
    private static final Path CONTENT = Path.of("build/resources/main/content");

    @Test void packLayoutBindsSparseContentAndRejectsMissingOrDuplicateButtons() {
        var legend = java.util.Map.of('M', "models", 'P', "previous", 'S', "sounds", 'N', "next", 'C', "content");
        var layout = PackLayout.parse(java.util.List.of("M..CP.SNC"), legend);
        assertEquals(java.util.List.of(3, 8), layout.content());
        assertEquals(4, layout.previous());
        assertEquals(0, layout.models());
        assertThrows(IllegalArgumentException.class, () -> PackLayout.parse(java.util.List.of("MM.CP.SNC"), legend));
        assertThrows(IllegalArgumentException.class, () -> PackLayout.parse(java.util.List.of("M...P.SN."), legend));
        assertThrows(IllegalArgumentException.class, () -> PackLayout.parse(java.util.List.of("M...P.S.C"), legend));
    }

    private static JsonObject read(Path path) throws IOException {
        return JsonParser.parseString(Files.readString(path)).getAsJsonObject();
    }

    @Test void sameVersionRebrandOnlyReplacesStockTitles(@TempDir Path path) throws IOException {
        for (String locale : java.util.List.of("en_us", "zh_cn")) {
            Path source = Path.of("build/resources/main/content/resourcepack/assets/maidtales/lang", locale + ".json");
            Path installed = path.resolve("resourcepack/assets/maidtales/lang/" + locale + ".json");
            Files.createDirectories(installed.getParent());
            JsonObject old = new JsonObject();
            boolean zh = locale.equals("zh_cn");
            old.addProperty("maidtales.gui.status.header", zh ? "小萌女仆（XiaoMengMaid）" : "XiaoMengMaid");
            old.addProperty("maidtales.gui.hub.title", zh ? "小萌女仆 · 主菜单" : "XiaoMengMaid · Main Menu");
            old.addProperty("maidtales.gui.help.title", "Local help");
            old.addProperty("maidtales.gui.config.modify-failed", zh ? "修改失败：{error}" : "Modify failed: {error}");
            Files.writeString(installed, old.toString());
            ClientResources.installLanguage(source, path);
            JsonObject updated = read(installed);
            assertTrue(updated.get("maidtales.gui.config.modify-failed").getAsString().contains("%s"));
            assertTrue(updated.has("maidtales.packs.title"));
            assertEquals("MaidTales", updated.get("maidtales.gui.status.header").getAsString());
            assertEquals(zh ? "MaidTales · 主菜单" : "MaidTales · Main Menu",
                    updated.get("maidtales.gui.hub.title").getAsString());
            assertEquals("Local help", updated.get("maidtales.gui.help.title").getAsString());
            assertTrue(updated.get("maidtales.gui.compat.title").getAsString().startsWith("MaidTales · "));
            String once = Files.readString(installed);
            ClientResources.installLanguage(source, path);
            assertEquals(once, Files.readString(installed));
        }
    }

    @Test void upgradeLanguageKeepsCustomValues(@TempDir Path path) throws IOException {
        Path source = path.resolve("en_us.json");
        Path target = path.resolve("resourcepack/assets/maidtales/lang/en_us.json");
        Files.createDirectories(target.getParent());
        Files.writeString(source, """
                {"maidtales.gui.sound.click":"Select","maidtales.gui.sound.preview":"Preview",
                 "maidtales.gui.sound.selected":"Selected","unrelated":"new"}
                """);
        Files.writeString(target, """
                {"maidtales.gui.sound.click":"Click to switch","maidtales.gui.sound.selected":"Local","unrelated":"old"}
                """);
        ClientResources.installLanguage(source, path);
        String once = Files.readString(target);
        JsonObject updated = JsonParser.parseString(once).getAsJsonObject();
        assertEquals("Local", updated.get("maidtales.gui.sound.selected").getAsString());
        assertEquals("old", updated.get("unrelated").getAsString());
        assertEquals("Preview", updated.get("maidtales.gui.sound.preview").getAsString());
        assertEquals("Select", updated.get("maidtales.gui.sound.click").getAsString());
        ClientResources.installLanguage(source, path);
        assertEquals(once, Files.readString(target));
    }

    @Test void legacyLanguageIsCopiedIntoNewNamespaceAndCustomTextWins(@TempDir Path path) throws IOException {
        Path source = CONTENT.resolve("resourcepack/assets/maidtales/lang/en_us.json");
        Path legacy = path.resolve("resourcepack/assets/xiaomengmaid/lang/en_us.json");
        Path current = path.resolve("resourcepack/assets/maidtales/lang/en_us.json");
        Files.createDirectories(legacy.getParent());
        Files.writeString(legacy, """
                {"xiaomengmaid.gui.help.title":"Local help","xiaomengmaid.gui.hub.title":"Old hub",
                 "unrelated":"keep"}
                """);
        Files.createDirectories(current.getParent());
        Files.writeString(current, "{\"maidtales.gui.hub.title\":\"New hub\"}");
        ClientResources.installLanguage(source, path);
        JsonObject updated = read(current);
        assertEquals("New hub", updated.get("maidtales.gui.hub.title").getAsString());
        assertEquals("Local help", updated.get("maidtales.gui.help.title").getAsString());
        assertFalse(updated.has("unrelated"));
        assertEquals("keep", read(legacy).get("unrelated").getAsString());
        assertTrue(Files.exists(legacy), "edited old language remains available for rollback");
    }

    @Test void extraLegacyLanguageMigratesOnlyMaidKeys(@TempDir Path path) throws IOException {
        Path legacy = path.resolve("content/resourcepack/assets/xiaomengmaid/lang/zh_tw.json");
        Path current = path.resolve("content/resourcepack/assets/maidtales/lang/zh_tw.json");
        Files.createDirectories(legacy.getParent());
        Files.writeString(legacy, """
                {"xiaomengmaid.gui.hub.title":"自訂主選單","other.plugin.key":"保持原處"}
                """);
        Files.writeString(legacy.resolveSibling("it_it.json"), "{\"other.plugin.key\":\"Hello\"}");
        var log = java.util.logging.Logger.getAnonymousLogger();
        ClientResources.migrateExtraLanguages(CONTENT, path.resolve("content"), log);
        assertEquals("自訂主選單", read(current).get("maidtales.gui.hub.title").getAsString());
        assertFalse(read(current).has("other.plugin.key"));
        assertEquals("保持原處", read(legacy).get("other.plugin.key").getAsString());
        assertFalse(Files.exists(current.resolveSibling("it_it.json")));
        String once = Files.readString(current);
        ClientResources.migrateExtraLanguages(CONTENT, path.resolve("content"), log);
        assertEquals(once, Files.readString(current));
    }

    @Test void stockUpgradeAndFreshInstallAgree(@TempDir Path path) throws IOException {
        for (String name : java.util.List.of("en_us.json", "zh_cn.json")) {
            String relative = "resourcepack/assets/maidtales/lang/" + name;
            Path source = CONTENT.resolve(relative);
            Path legacy = path.resolve(relative.replace("maidtales", "xiaomengmaid"));
            Files.createDirectories(legacy.getParent());
            Files.writeString(legacy, Files.readString(source).replace("maidtales.", "xiaomengmaid."));
            ClientResources.installLanguage(source, path);
            assertFalse(Files.exists(legacy));
            ClientResources.installLanguage(source, path.resolve("new"));
            assertEquals(read(source), read(path.resolve(relative)));
            assertEquals(read(source), read(path.resolve("new").resolve(relative)));
        }
    }

    @Test void retireOnlyDefaultSlicesAfterInstallation(@TempDir Path resources) throws IOException {
        String relative = "configuration/bubble_slices.yml";
        Path content = resources.resolve("touhou_little_maid");
        Path legacy = resources.resolve("xiaomengmaid_dialogue").resolve(relative);
        String stock = """
                images:
                  touhou_little_maid:bubble_dialogue_slices:
                    file: touhou_little_maid:font/bubble_frame.png
                    grid-size: "1,6"
                    height: 24
                    ascent: 8
                    font: touhou_little_maid:bubble_dialogue
                """;
        Files.createDirectories(legacy.getParent());
        Files.writeString(legacy, stock);
        ClientResources.retireDialoguePack(CONTENT, content);
        assertTrue(Files.exists(legacy));
        for (String asset : java.util.List.of(relative, "resourcepack/assets/touhou_little_maid/textures/font/bubble_frame.png")) {
            Files.createDirectories(content.resolve(asset).getParent());
            Files.copy(CONTENT.resolve(asset), content.resolve(asset));
        }
        Files.writeString(legacy, stock + "# user");
        ClientResources.retireDialoguePack(CONTENT, content);
        assertEquals(stock + "# user", Files.readString(legacy));
        Files.writeString(legacy, stock.replace("\n", "\r\n"));
        Path extra = Files.writeString(legacy.resolveSibling("custom.yml"), "local");
        ClientResources.retireDialoguePack(CONTENT, content);
        ClientResources.retireDialoguePack(CONTENT, content);
        assertFalse(Files.exists(legacy));
        assertEquals("local", Files.readString(extra));
    }
}
