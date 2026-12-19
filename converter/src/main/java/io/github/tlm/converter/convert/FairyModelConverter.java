package io.github.tlm.converter.convert;

import com.google.gson.Gson;
import com.google.gson.GsonBuilder;
import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import io.github.tlm.converter.bedrock.BedrockGeometry;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;

/**
 * 把模组妖精（普通/新版/幼年）Bedrock 模型与 18 色贴图转换为 BetterModel bbmodel。
 * 每种颜色一个模型，避免运行时无法按妖精类型切换贴图。
 */
public final class FairyModelConverter {

    private static final Gson GSON = new GsonBuilder().create();
    private static final String[] TEMPLATES = {"maid_fairy", "new_maid_fairy", "baby_maid_fairy"};
    private static final int COLOR_COUNT = 18;

    private FairyModelConverter() {
    }

    public static void main(String[] args) throws IOException {
        if (args.length < 2) {
            throw new IllegalArgumentException("usage: <input> <output>");
        }
        Path input = Path.of(args[0]);
        Path output = Path.of(args[1]);
        Files.createDirectories(output);
        for (String template : TEMPLATES) {
            Path json = input.resolve(template + ".json");
            Path textures = input.resolve(template + "_textures");
            JsonObject root = JsonParser.parseString(Files.readString(json, StandardCharsets.UTF_8))
                    .getAsJsonObject();
            BedrockGeometry geometry = BedrockGeometry.parse(root);
            for (int color = 0; color < COLOR_COUNT; color++) {
                String variant = template + "_" + color;
                Path texture = textures.resolve("maid_fairy_" + color + ".png");
                String modelName = "tlm_" + variant;
                BbModelWriter writer = new BbModelWriter(modelName, geometry,
                        Files.readAllBytes(texture), List.of(), List.of());
                Files.writeString(output.resolve(modelName + ".bbmodel"),
                        GSON.toJson(writer.write()), StandardCharsets.UTF_8);
            }
        }
    }
}
