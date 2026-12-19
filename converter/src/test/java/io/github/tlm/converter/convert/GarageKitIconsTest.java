package io.github.tlm.converter.convert;

import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import javax.imageio.ImageIO;
import java.awt.image.BufferedImage;
import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Arrays;
import java.util.Base64;
import java.util.Set;

import static org.junit.jupiter.api.Assertions.*;

final class GarageKitIconsTest {
    private static final Path BASE = Path.of("../plugin/src/main/resources/models/tlm_block_garage_kit.bbmodel");

    @Test
    void previewEvaluatesAngleConversionsInIdleScale() throws IOException {
        var animation = """
                {"animations":{"idle":{"bones":{
                  "visible":{"scale":["math.to_deg(math.pi / 2)","math.to_rad(180)",1]},
                  "hidden":{"scale":"math.to_deg(math.to_rad(-45)) == -45 ? 0 : 1"}
                }}}}
                """;
        assertEquals(Set.of("hidden"), GarageKitVisibility.hidden(
                new JsonObject(), animation.getBytes(StandardCharsets.UTF_8)));
    }

    @Test
    void menuProjectionContainsOnlyMaidPixelsAndMatchesBuildOutput(@TempDir Path root) throws IOException {
        Path model = fixture(root);
        var entry = JsonParser.parseString("""
                {"kind":"maid","key":"sample","render_entity_scale":0.8}
                """).getAsJsonObject();
        var previews = GarageKitIcons.renderPreviews(model, BASE, entry, null, root);
        assertArrayEquals(GarageKitIcons.renderPng(model, BASE, entry, null, root), previews.garage());
        var garage = ImageIO.read(new ByteArrayInputStream(previews.garage()));
        var menu = ImageIO.read(new ByteArrayInputStream(previews.maid()));
        assertEquals(64, menu.getWidth());
        assertEquals(64, menu.getHeight());
        int[] pixels = menu.getRGB(0, 0, 64, 64, null, 0, 64);
        assertTrue(Arrays.stream(pixels).anyMatch(p -> p == 0xffff0000));
        assertTrue(Arrays.stream(pixels).anyMatch(p -> p == 0xff00ff00));
        assertTrue(Arrays.stream(pixels).allMatch(p -> p == 0 || p == 0xffff0000 || p == 0xff00ff00));
        assertTrue(Arrays.stream(garage.getRGB(0, 0, 64, 64, null, 0, 64))
                .anyMatch(p -> p != 0 && p != 0xffff0000 && p != 0xff00ff00));

        Files.writeString(root.resolve("sample.bbmodel"), Files.readString(model).replace("../second.png", "second.png"));
        Files.writeString(root.resolve("tlm_models.json"), "[" + entry + "]");
        Path kits = root.resolve("garage-icons"), maids = root.resolve("maid-icons");
        GarageKitIcons.main(new String[]{root.toString(), BASE.toString(), kits.toString(), maids.toString()});
        assertArrayEquals(previews.garage(), Files.readAllBytes(kits.resolve("sample.png")));
        assertArrayEquals(previews.maid(), Files.readAllBytes(maids.resolve("sample.png")));
    }

    @Test
    void inlineGroupsAndMultipleTexturesUseFaceReferences(@TempDir Path root) throws IOException {
        var model = fixture(root);
        var icon = GarageKitIcons.renderPng(model, BASE, new JsonObject(), null, root);
        var image = ImageIO.read(new ByteArrayInputStream(icon));
        assertEquals(64, image.getWidth());
        int[] pixels = image.getRGB(0, 0, 64, 64, null, 0, 64);
        assertTrue(Arrays.stream(pixels).anyMatch(pixel -> pixel == 0xffff0000));
        assertTrue(Arrays.stream(pixels).anyMatch(pixel -> pixel == 0xff00ff00));

        var json = JsonParser.parseString(Files.readString(model)).getAsJsonObject();
        var group = json.getAsJsonArray("outliner").get(0).getAsJsonObject();
        group.addProperty("visibility", false);
        Files.writeString(model, json.toString());
        assertThrows(IOException.class, () -> GarageKitIcons.renderPng(model, BASE, new JsonObject(), null, root));
    }

    @Test
    void fingerprintUsesVisualDataAndTracksTextureOnlyEdits(@TempDir Path root) throws IOException {
        Path model = fixture(root);
        var entry = new JsonObject();
        Path gecko = root.resolve("idle.json");
        String first = GarageKitIcons.fingerprint(model, BASE, entry, gecko, root);
        byte[] old = GarageKitIcons.renderPng(model, BASE, entry, gecko, root);
        entry.addProperty("display_name", "Renamed");
        Files.write(root.resolve("unused.png"), png(0xffff00ff));
        assertEquals(first, GarageKitIcons.fingerprint(model, BASE, entry, gecko, root));

        Files.write(root.resolve("second.png"), png(0xff0000ff));
        String changed = GarageKitIcons.fingerprint(model, BASE, entry, gecko, root);
        assertNotEquals(first, changed);
        assertFalse(Arrays.equals(old, GarageKitIcons.renderPng(model, BASE, entry, gecko, root)));
        entry.addProperty("render_entity_scale", 0.45);
        String scaled = GarageKitIcons.fingerprint(model, BASE, entry, gecko, root);
        assertNotEquals(changed, scaled);
        Files.writeString(gecko, """
                {"animations":{"idle":{"bones":{"root":{"scale":0}}}}}
                """);
        String hidden = GarageKitIcons.fingerprint(model, BASE, entry, gecko, root);
        assertNotEquals(scaled, hidden);
        assertThrows(IOException.class, () -> GarageKitIcons.renderPng(model, BASE, entry, gecko, root));
        assertThrows(IOException.class, () -> GarageKitIcons.renderPreviews(model, BASE, entry, gecko, root));

        Path base = root.resolve("new-base.bbmodel");
        Files.writeString(base, Files.readString(BASE) + "\n");
        assertNotEquals(hidden, GarageKitIcons.fingerprint(model, base, entry, gecko, root));
        Files.writeString(model, Files.readString(model).replace("\"origin\":[0,0,0]", "\"origin\":[0,1,0]"));
        assertNotEquals(hidden, GarageKitIcons.fingerprint(model, BASE, entry, gecko, root));
    }

    @Test
    void malformedImageDoesNotDecodeOnFingerprint(@TempDir Path root) throws IOException {
        Path file = fixture(root);
        Files.writeString(root.resolve("second.png"), "invalid");
        assertEquals(64, GarageKitIcons.fingerprint(file, BASE, new JsonObject(), null, root).length());
        assertThrows(IOException.class, () -> GarageKitIcons.renderPng(file, BASE, new JsonObject(), null, root));
    }

    @Test
    void outsideAndOversizedTexturesCannotBeRead(@TempDir Path temp) throws IOException {
        Path root = Files.createDirectory(temp.resolve("pack"));
        var file = fixture(root);
        String saved = Files.readString(file);
        Files.write(temp.resolve("second.png"), png(0xff00ff00));
        Files.writeString(file, saved.replace("../second.png", "../../second.png"));
        assertThrows(IOException.class, () -> GarageKitIcons.fingerprint(file, BASE, new JsonObject(), null, root));
        assertThrows(IOException.class, () -> GarageKitIcons.renderPng(file, BASE, new JsonObject(), null, root));
        Files.writeString(file, saved);
        try (var channel = Files.newByteChannel(root.resolve("second.png"), java.nio.file.StandardOpenOption.WRITE)) {
            channel.position(16 * 1024 * 1024);
            channel.write(java.nio.ByteBuffer.wrap(new byte[]{0}));
        }
        assertThrows(IOException.class, () -> GarageKitIcons.fingerprint(file, BASE, new JsonObject(), null, root));
    }

    private static Path fixture(Path root) throws IOException {
        var model = Files.createDirectories(root.resolve("nested")).resolve("sample.bbmodel");
        Files.write(root.resolve("second.png"), png(0xff00ff00));
        return Files.writeString(model, """
                {"textures":[{"source":"data:image/png;base64,%s"},{"relative_path":"../second.png","uuid":"second"}],
                 "outliner":[{"name":"root","origin":[0,0,0],"children":["a","b"]}],
                 "elements":[
                    {"uuid":"a","from":[-8,0,-2],"to":[0,20,2],"faces":{"north":{"uv":[0,0,1,1],"texture":0}}},
                    {"uuid":"b","from":[0,0,-2],"to":[8,20,2],"faces":{"north":{"uv":[0,0,1,1],"texture":"second"}}}
                 ]}
                """.formatted(Base64.getEncoder().encodeToString(png(0xffff0000))));
    }

    private static byte[] png(int argb) throws IOException {
        var image = new BufferedImage(1, 1, BufferedImage.TYPE_INT_ARGB);
        image.setRGB(0, 0, argb);
        var out = new ByteArrayOutputStream();
        ImageIO.write(image, "png", out);
        return out.toByteArray();
    }
}
