package io.github.tlm.folia.open;

import com.google.gson.JsonParser;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.*;

class PackMetaCompatTest {
    @Test void metadataTracksVanillaDataFormat() {
        String[] versions = {"1.21.5", "1.21.6", "1.21.7", "1.21.8", "1.21.9", "1.21.10", "1.21.11",
                "26.1.2", "26.2", "26.3", "26.4"};
        int[] formats = {71, 80, 81, 81, 88, 88, 94, 101, 107, 121, 129};
        for (int i = 0; i < versions.length; i++) {
            String json = PackMetaCompat.metadata("maid", versions[i]);
            var pack = JsonParser.parseString(json).getAsJsonObject().getAsJsonObject("pack");
            assertEquals("maid", pack.get("description").getAsString());
            if (formats[i] < 88) {
                assertEquals(formats[i], pack.get("pack_format").getAsInt(), versions[i]);
                assertFalse(pack.has("min_format"));
                assertFalse(pack.has("max_format"));
            } else {
                assertFalse(pack.has("pack_format"));
                assertTrue(pack.get("min_format").getAsInt() <= formats[i], versions[i]);
                assertTrue(pack.get("max_format").getAsInt() >= formats[i], versions[i]);
            }
        }
    }
}
