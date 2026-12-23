package io.github.tlm.folia.open;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;

import static org.junit.jupiter.api.Assertions.*;

final class ChestLootConfigTest {
    private static final Path BUNDLED = Path.of("build/resources/main/content").resolve(ChestLootConfig.PATH);
    private static final String CURRENT = "maidtales:chest_loot_modifier:";
    private static final String OLD = "xiaomengmaid:chest_loot_modifier:";

    @Test void migrateStockAndPreserveLineEndings(@TempDir Path root) throws IOException {
        Path file = root.resolve(ChestLootConfig.PATH);
        assertFalse(ChestLootConfig.migrateLegacy(BUNDLED, file));
        Files.createDirectories(file.getParent());
        String stock = Files.readString(BUNDLED).replace("\r\n", "\n");
        assertTrue(stock.contains(CURRENT));
        assertFalse(stock.contains(OLD));
        for (String newline : new String[]{"\n", "\r\n"}) {
            String current = stock.replace("\n", newline);
            Files.writeString(file, current.replace(CURRENT, OLD));
            assertTrue(ChestLootConfig.migrateLegacy(BUNDLED, file));
            assertEquals(current, Files.readString(file));
            assertFalse(ChestLootConfig.migrateLegacy(BUNDLED, file));
            assertEquals(current, Files.readString(file));
        }
    }

    @Test void retainCustomLegacyConfig(@TempDir Path root) throws IOException {
        Path file = root.resolve(ChestLootConfig.PATH);
        Files.createDirectories(file.getParent());
        String custom = Files.readString(BUNDLED).replace(CURRENT, OLD).replace("weight: 2", "weight: 7");
        Files.writeString(file, custom);
        assertTrue(ChestLootConfig.migrateLegacy(BUNDLED, file));
        assertEquals(custom, Files.readString(file));
    }
}
