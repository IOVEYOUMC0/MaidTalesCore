package io.github.tlm.converter.convert;

import com.google.gson.JsonObject;
import com.google.gson.JsonParser;

import javax.imageio.ImageIO;
import java.awt.image.BufferedImage;
import java.nio.file.Files;
import java.nio.file.Path;

/** Standalone conversion regression for generated YSMParser fixtures. */
public final class YsmParserExportConverterTest {

    private YsmParserExportConverterTest() {
    }

    public static void main(String[] args) throws Exception {
        Path root = Path.of(args[0]);
        Path input = root.resolve("input");
        Path output = root.resolve("output");
        Files.createDirectories(input.resolve("models"));
        Files.createDirectories(input.resolve("textures"));
        Files.createDirectories(input.resolve("animations"));
        Files.createDirectories(input.resolve("controller"));

        Files.writeString(input.resolve("models/main.json"), """
                {"format_version":"1.12.0","minecraft:geometry":[{"description":{
                "identifier":"geometry.fixture","texture_width":2,"texture_height":2},
                "bones":[{"name":"Root","pivot":[0,0,0],"cubes":[{"origin":[-1,0,-1],
                "size":[2,2,2],"uv":[0,0]}]}]}]}
                """);
        BufferedImage texture = new BufferedImage(2, 2, BufferedImage.TYPE_INT_ARGB);
        texture.setRGB(0, 0, 0xFFFF0000);
        texture.setRGB(1, 0, 0xFF00FF00);
        texture.setRGB(0, 1, 0xFF0000FF);
        texture.setRGB(1, 1, 0xFFFFFFFF);
        ImageIO.write(texture, "png", input.resolve("textures/default.png").toFile());
        Files.writeString(input.resolve("animations/main.animation.json"), """
                {"format_version":"1.8.0","animations":{"idle":{"loop":true,
                "animation_length":1,"bones":{"Root":{"rotation":{"0.0":[0,0,0],"1.0":[0,10,0]}}}}}}
                """);
        Files.writeString(input.resolve("animations/extra.animation.json"), """
                {"format_version":"1.8.0","animations":{"dance":{"loop":true,
                "animation_length":2,"bones":{"Root":{"rotation":{"0.0":[0,0,0]}}}}}}
                """);
        Files.writeString(input.resolve("controller/main.animation_controllers.json"), "{}");

        var result = YsmParserExportConverter.convert(input, output, "fixture");
        check(result.animationCount() == 2, "all exported animations are parsed");
        check(result.controllerCount() == 1, "YSM controller presence is reported");

        JsonObject model = JsonParser.parseString(Files.readString(result.modelFile())).getAsJsonObject();
        check(model.getAsJsonArray("groups").size() == 1, "all fixture geometry is represented once");
        check(model.getAsJsonArray("animations").isEmpty(), "Gecko clips are not double-driven by BetterModel");
        JsonObject gecko = JsonParser.parseString(Files.readString(result.animationFile())).getAsJsonObject();
        JsonObject animations = gecko.getAsJsonObject("animations");
        check(animations.has("idle") && animations.has("dance"), "all clips are written to the Gecko sidecar");
        check(model.getAsJsonArray("textures").get(0).getAsJsonObject().get("source")
                .getAsString().startsWith("data:image/png;base64,"), "texture is embedded as a PNG data URI");
        System.out.println("YsmParserExportConverterTest PASS: 6 assertions");
    }

    private static void check(boolean condition, String message) {
        if (!condition) {
            throw new AssertionError(message);
        }
    }
}
