package io.github.tlm.folia.open;

import com.google.gson.JsonArray;
import com.google.gson.JsonParser;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import javax.imageio.ImageIO;
import java.nio.ByteBuffer;
import java.nio.file.Files;
import java.security.MessageDigest;
import java.nio.file.Path;
import java.util.Set;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.*;

final class GarageKitAssetsTest {
    private static final Path JAR = Path.of("build/resources/main");
    private static final String CONFIG = "configuration/furniture.yml";
    private static final String ROOT = "resourcepack/assets/touhou_little_maid/";
    private static final String ICON = ROOT + "models/item/garage_kit_icon.json";
    private static final String FOX = "tlm_maid_geckolib__winefox";

    private static void copyDefaults(Path content) throws Exception {
        for (String file : new String[]{CONFIG, ICON}) {
            Files.createDirectories(content.resolve(file).getParent());
            Files.copy(JAR.resolve("content").resolve(file), content.resolve(file));
        }
    }

    @Test
    void upgradesOnlyTheOldDefaultSection(@TempDir Path content) throws Exception {
        copyDefaults(content);
        Path config = content.resolve(CONFIG);
        String text = Files.readString(config).replace("\r\n", "\n");
        int kit = text.indexOf("  touhou_little_maid:garage_kit:\n");
        int from = text.indexOf("            hitboxes:\n", kit);
        int to = text.indexOf("        loot:\n", from);
        String legacy = Files.readString(JAR.resolve("legacy-garage-hitboxes.txt")).replace("\r\n", "\n");
        String old = text.substring(0, from) + legacy + text.substring(to);
        Files.writeString(config, old.replace("\n", "\r\n") + "# local\r\n");
        Files.writeString(content.resolve(ICON), """
                {"parent":"minecraft:item/generated","textures":{"layer0":"touhou_little_maid:item/entity_placeholder"}}
                """);
        GarageKitAssets.migrate(JAR, content);
        assertEquals(text.replace("\n", "\r\n") + "# local\r\n", Files.readString(config));
        assertEquals(Files.readString(JAR.resolve("content").resolve(ICON)), Files.readString(content.resolve(ICON)));
        String edited = old.substring(0, from) + legacy.replace("0.5", "0.4") + old.substring(from + legacy.length());
        Files.writeString(config, edited);
        Files.writeString(content.resolve(ICON), "{\"parent\":\"example:edited\"}");
        GarageKitAssets.migrate(JAR, content);
        assertEquals(edited, Files.readString(config));
        assertEquals("{\"parent\":\"example:edited\"}", Files.readString(content.resolve(ICON)));
    }

    private static Map<String, String> verifySelectors(Path root) throws Exception {
        var garage = mapped(root, "garage_kit_preview", "touhou_little_maid:item/garage_kit_icon", "garage_kit");
        var maid = mapped(root, "maid_model_preview", "minecraft:item/armor_stand", "maid_model");
        assertEquals(garage, maid);
        for (String key : garage.values()) {
            Path figure = root.resolve("textures/item/garage_kit/" + key + ".png");
            Path icon = root.resolve("textures/item/maid_model/" + key + ".png");
            assertNotEquals(-1L, Files.mismatch(figure, icon), key);
        }
        return maid;
    }

    private static Map<String, String> mapped(Path root, String name, String fallback, String folder) throws Exception {
        var result = new java.util.HashMap<String, String>();
        var select = JsonParser.parseString(Files.readString(root.resolve("items/" + name + ".json")))
                .getAsJsonObject().getAsJsonObject("model");
        assertEquals("minecraft:select", select.get("type").getAsString());
        assertEquals("minecraft:custom_model_data", select.get("property").getAsString());
        assertEquals(0, select.get("index").getAsInt());
        assertEquals(fallback, select.getAsJsonObject("fallback").get("model").getAsString());
        for (var entry : select.getAsJsonArray("cases")) {
            var element = entry.getAsJsonObject();
            String id = element.get("when").getAsString();
            String path = element.getAsJsonObject("model").get("model").getAsString();
            String prefix = "touhou_little_maid:item/" + folder + "/";
            assertTrue(path.startsWith(prefix));
            String key = path.substring(prefix.length());
            assertNull(result.put(id, key));
            Path json = root.resolve("models/item/" + folder + "/" + key + ".json");
            var model = JsonParser.parseString(Files.readString(json)).getAsJsonObject();
            assertEquals("minecraft:item/generated", model.get("parent").getAsString());
            assertEquals(path, model.getAsJsonObject("textures").get("layer0").getAsString());
            assertEquals(64, ImageIO.read(root.resolve("textures/item/" + folder + "/" + key + ".png").toFile()).getWidth());
        }
        return result;
    }

    private static void assertRemoved(Path root, String resource) {
        for (String folder : new String[]{"maid_model", "garage_kit"}) {
            assertFalse(Files.exists(root.resolve("textures/item/" + folder + "/" + resource + ".png")));
            assertFalse(Files.exists(root.resolve("models/item/" + folder + "/" + resource + ".json")));
        }
    }

    @Test
    void disabledPreviewFallsBackAndCanBeRestored(@TempDir Path content) throws Exception {
        copyDefaults(content);
        var entries = JsonParser.parseString(Files.readString(JAR.resolve("runtime/tlm_models.json"))).getAsJsonArray();
        JsonArray selected = new JsonArray(), fallback = new JsonArray();
        for (var element : entries) {
            var name = element.getAsJsonObject().get("model_id").getAsString();
            if ("touhou_little_maid:hakurei_reimu".equals(name)) fallback.add(element);
            if ("geckolib:winefox".equals(name)) selected.add(element);
        }
        selected.addAll(fallback);
        assertEquals(2, selected.size());
        Path root = content.resolve(ROOT);
        Path fox = root.resolve("textures/item/garage_kit/" + FOX + ".png");
        Path definition = root.resolve("items/garage_kit_preview.json");
        for (boolean enabled : new boolean[]{true, false, true}) {
            GarageKitAssets.install(JAR, content, new ModelAssetFilter.Selection(
                    enabled ? Set.of() : Set.of(FOX + ".bbmodel"), enabled ? selected : fallback));
            var select = JsonParser.parseString(Files.readString(definition)).getAsJsonObject().getAsJsonObject("model");
            assertEquals("minecraft:custom_model_data", select.get("property").getAsString());
            assertEquals("touhou_little_maid:item/garage_kit_icon",
                    select.getAsJsonObject("fallback").get("model").getAsString());
            assertEquals(enabled ? 2 : 1, select.getAsJsonArray("cases").size());
            var paths = verifySelectors(root);
            assertEquals(enabled, paths.containsKey("geckolib:winefox"));
            if (!enabled) assertRemoved(root, FOX);
            assertEquals(enabled, Files.exists(fox));
            assertEquals(enabled, Files.exists(root.resolve("models/item/garage_kit/" + FOX + ".json")));
        }
    }

    @Test
    void importedPreviewsAreCachedRepairedAndRemoved(@TempDir Path plugins) throws Exception {
        Path data = plugins.resolve("MaidTalesCore");
        Path content = plugins.resolve("CraftEngine/resources/touhou_little_maid");
        Path models = Files.createDirectories(plugins.resolve("BetterModel/models/touhou_little_maid"));
        Path pack = Files.createDirectories(models.resolve("imported/vendor.test/nested"));
        Files.copy(JAR.resolve("models/tlm_block_garage_kit.bbmodel"), models.resolve("tlm_block_garage_kit.bbmodel"));
        copyDefaults(content);
        JsonArray bundled = new JsonArray();
        var manifest = JsonParser.parseString(Files.readString(JAR.resolve("runtime/tlm_models.json"))).getAsJsonArray();
        for (var e : manifest) {
            if ("touhou_little_maid:hakurei_reimu".equals(e.getAsJsonObject().get("model_id").getAsString())) {
                bundled.add(e);
            }
        }
        var selection = new ModelAssetFilter.Selection(Set.of(), bundled);
        GarageKitAssets.install(JAR, content, selection);
        var service = new ImportedGarageKitPreviews(data, java.util.logging.Logger.getAnonymousLogger());
        String key = "tlm_maid_vendor.test__fox";
        String single = "tlm_maid_geckolib__reimu_test";
        Path fox = pack.resolve(key + ".bbmodel");
        Path reimu = models.resolve(single + ".bbmodel");
        Files.copy(JAR.resolve("models/" + FOX + ".bbmodel"), fox);
        Files.copy(JAR.resolve("models/tlm_maid_touhou_little_maid__hakurei_reimu.bbmodel"), reimu);
        Path gecko = Files.createDirectories(pack.resolveSibling(".gecko")).resolve(key + ".json");
        Files.copy(JAR.resolve("runtime/gecko/" + FOX + ".json"), gecko);
        var sources = Map.of("vendor.test:fox", "{\"key\":\"" + key + "\",\"preview_path\":\"nested/" + key + ".bbmodel\"}",
                "geckolib:reimu_test", "{\"key\":\"" + single + "\",\"preview_path\":\"" + single + ".bbmodel\"}");
        var first = service.refresh(sources);
        assertEquals(new ImportedGarageKitPreviews.Result(0, 2, 0), first);
        Path selector = content.resolve(ROOT + "items/garage_kit_preview.json");
        Path root = content.resolve(ROOT);
        var full = verifySelectors(root);
        assertEquals(3, full.size());
        // 第二个目标不可写时，前一个选择器和待移除图标仍需保留，恢复后允许再次同步。
        Path menuSelector = root.resolve("items/maid_model_preview.json");
        String oldMenu = Files.readString(menuSelector);
        String oldFigure = Files.readString(selector);
        Files.delete(menuSelector);
        Files.createDirectory(menuSelector);
        assertThrows(java.io.IOException.class, () -> service.refresh(Map.of()));
        assertEquals(oldFigure, Files.readString(selector));
        Files.delete(menuSelector);
        Files.writeString(menuSelector, oldMenu);
        assertEquals(full, verifySelectors(root));
        String resource = full.get("vendor.test:fox");
        assertTrue(resource.startsWith("imported/"));
        String before = Files.readString(selector);
        assertTrue(before.contains("vendor.test:fox"));
        assertTrue(before.contains("geckolib:reimu_test"));
        assertEquals(new ImportedGarageKitPreviews.Result(2, 0, 0), service.refresh(sources));
        GarageKitAssets.install(JAR, content, selection);
        assertEquals(before, Files.readString(selector));
        Path cache = data.resolve("garage-kit-cache");
        // 模拟旧版本单图缓存与同名安装目录升级，命中已有手办也必须补齐无底座图。
        Path old = cache.resolve(resource.substring("imported/".length()) + ".cache");
        byte[] figure = Files.readAllBytes(root.resolve("textures/item/garage_kit/" + resource + ".png"));
        byte[] sum = MessageDigest.getInstance("SHA-256").digest(figure);
        Files.write(old, ByteBuffer.allocate(32 + figure.length).put(sum).put(figure).array());
        Path menuIcon = root.resolve("textures/item/maid_model/" + resource + ".png");
        Files.delete(menuIcon);
        assertEquals(new ImportedGarageKitPreviews.Result(1, 1, 0), service.refresh(sources));
        assertEquals(full, verifySelectors(root));
        Files.delete(menuIcon);
        assertEquals(new ImportedGarageKitPreviews.Result(2, 0, 0), service.refresh(sources));
        assertEquals(full, verifySelectors(root));
        var onlySingle = Map.of("geckolib:reimu_test", sources.get("geckolib:reimu_test"));
        assertEquals(1, service.refresh(onlySingle).cached());
        assertRemoved(root, resource);
        assertEquals(2, verifySelectors(root).size());
        assertEquals(2, service.refresh(sources).cached());
        assertEquals(full, verifySelectors(root));
        try (var files = Files.list(cache)) {
            Files.writeString(files.findFirst().orElseThrow(), "broken");
        }
        assertEquals(new ImportedGarageKitPreviews.Result(1, 1, 0), service.refresh(sources));
        Path png = content.resolve(ROOT + "textures/item/garage_kit/imported");
        try (var files = Files.list(png)) {
            Files.delete(files.findFirst().orElseThrow());
        }
        assertEquals(2, service.refresh(sources).cached());
        try (var files = Files.list(png)) {
            assertEquals(2, files.count());
        }
        Files.writeString(gecko, "{\"animations\":{}}");
        assertEquals(new ImportedGarageKitPreviews.Result(1, 1, 0), service.refresh(sources));
        assertNotEquals(before, Files.readString(selector));
        assertRemoved(root, resource);
        assertNotEquals(resource, verifySelectors(root).get("vendor.test:fox"));
        Files.writeString(fox, "broken");
        assertEquals(new ImportedGarageKitPreviews.Result(1, 0, 1), service.refresh(sources));
        assertFalse(Files.readString(selector).contains("vendor.test:fox"));
        assertTrue(Files.readString(selector).contains("geckolib:reimu_test"));
        assertEquals("broken", Files.readString(fox));
        assertFalse(verifySelectors(root).containsKey("vendor.test:fox"));
        PackSettings.write(data.resolve("runtime/disabled-model-packs.txt"), "geckolib\nvendor.test");
        assertEquals(new ImportedGarageKitPreviews.Result(0, 0, 0), service.refresh(sources));
        assertFalse(Files.readString(selector).contains("geckolib:reimu_test"));
        try (var files = Files.list(png)) {
            assertEquals(0, files.count());
        }
        assertEquals(1, verifySelectors(root).size());
        Files.delete(data.resolve("runtime/disabled-model-packs.txt"));
        assertEquals(1, service.refresh(onlySingle).cached());
        service.refresh(Map.of());
        assertEquals(1, verifySelectors(root).size());
        for (String path : full.values()) if (path.startsWith("imported/")) assertRemoved(root, path);
        assertFalse(Files.readString(selector).contains("geckolib:reimu_test"));
    }

    @Test
    void generatedIconsAreDistinctAndHaveTransparentMargins() throws Exception {
        checkIcons("garage-icons");
        checkIcons("maid-icons");
    }

    private static void checkIcons(String folder) throws Exception {
        var seen = new java.util.HashSet<Integer>();
        try (var files = Files.list(JAR.resolve(folder))) {
            for (var file : files.toList()) {
                var icon = ImageIO.read(file.toFile());
                int size = icon.getWidth();
                assertEquals(64, size);
                assertEquals(size, icon.getHeight());
                for (int i = 0; i < size; i++) {
                    assertEquals(0, icon.getRGB(i, 0) | icon.getRGB(i, size - 1)
                            | icon.getRGB(0, i) | icon.getRGB(size - 1, i), file.toString());
                }
                int[] pixels = icon.getRGB(0, 0, size, size, null, 0, size);
                assertTrue(java.util.Arrays.stream(pixels).anyMatch(pixel -> pixel != 0));
                seen.add(java.util.Arrays.hashCode(pixels));
            }
        }
        assertTrue(seen.size() > 200);
    }
}
