package io.github.tlm.converter.convert;

import com.google.gson.Gson;
import com.google.gson.GsonBuilder;
import com.google.gson.JsonArray;
import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import io.github.tlm.converter.bedrock.BedrockGeometry;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.stream.Stream;

/**
 * 把普通背包和功能背包的 Bedrock 模型转换成 BetterModel 的 bbmodel。
 *
 * <p>输入目录里每个 {@code *_backpack.json} 必须同名 {@code .png}；输出名去掉 {@code _backpack}
 * 后加 {@code tlm_backpack_} 前缀，例如 crafting_table_backpack → tlm_backpack_crafting_table。</p>
 */
public final class BackpackModelConverter {

    private static final Gson GSON = new GsonBuilder().create();

    private BackpackModelConverter() {
    }

    public static void main(String[] args) throws IOException {
        if (args.length < 2) {
            throw new IllegalArgumentException("usage: <input> <output>");
        }
        Path input = Path.of(args[0]);
        Path output = Path.of(args[1]);
        Files.createDirectories(output);
        try (Stream<Path> files = Files.list(input)) {
            for (Path json : (Iterable<Path>) files
                    .filter(path -> path.getFileName().toString().endsWith(".json"))::iterator) {
                String fileName = json.getFileName().toString();
                String base = fileName.substring(0, fileName.length() - ".json".length());
                Path texture = input.resolve(base + ".png");
                JsonObject root = JsonParser.parseString(Files.readString(json, StandardCharsets.UTF_8))
                        .getAsJsonObject();
                BedrockGeometry geometry = BedrockGeometry.parse(root);
                String modelName = "tlm_backpack_" + base.replace("_backpack", "");
                BbModelWriter writer = new BbModelWriter(modelName, geometry,
                        Files.readAllBytes(texture), List.of(), List.of());
                JsonObject bbmodel = writer.write();
                normalize(bbmodel);
                writer.addCutoutBackfaces(bbmodel);
                Files.writeString(output.resolve(modelName + ".bbmodel"),
                        GSON.toJson(bbmodel), StandardCharsets.UTF_8);
            }
        }
    }

    /**
     * 1.20 特殊背包模型按原渲染器的父骨骼空间建模，直接导入会比小/中/大背包大一圈且原点悬空。
     * 统一缩放到约 14 像素高、XZ 居中、底面落在模型原点，使用与小/中/大背包相同的挂点逻辑。
     */
    private static void normalize(JsonObject bbmodel) {
        if (!bbmodel.has("elements") || bbmodel.getAsJsonArray("elements").isEmpty()) {
            return;
        }
        JsonArray elements = bbmodel.getAsJsonArray("elements");
        double minX = Double.MAX_VALUE, minY = Double.MAX_VALUE, minZ = Double.MAX_VALUE;
        double maxX = -Double.MAX_VALUE, maxY = -Double.MAX_VALUE, maxZ = -Double.MAX_VALUE;
        for (var element : elements) {
            JsonObject cube = element.getAsJsonObject();
            JsonArray from = cube.getAsJsonArray("from");
            JsonArray to = cube.getAsJsonArray("to");
            for (int i = 0; i < 3; i++) {
                minX = Math.min(minX, Math.min(from.get(i).getAsDouble(), to.get(i).getAsDouble()));
                maxX = Math.max(maxX, Math.max(from.get(i).getAsDouble(), to.get(i).getAsDouble()));
                minY = Math.min(minY, Math.min(from.get(1).getAsDouble(), to.get(1).getAsDouble()));
                maxY = Math.max(maxY, Math.max(from.get(1).getAsDouble(), to.get(1).getAsDouble()));
                minZ = Math.min(minZ, Math.min(from.get(2).getAsDouble(), to.get(2).getAsDouble()));
                maxZ = Math.max(maxZ, Math.max(from.get(2).getAsDouble(), to.get(2).getAsDouble()));
                break;
            }
        }
        double height = maxY - minY;
        double scale = height > 0 ? Math.min(1.0, 14.0 / height) : 1.0;
        double centerX = (minX + maxX) / 2.0;
        double centerZ = (minZ + maxZ) / 2.0;
        for (var element : elements) {
            JsonObject cube = element.getAsJsonObject();
            scaleArray(cube.getAsJsonArray("from"), scale, centerX, minY, centerZ);
            scaleArray(cube.getAsJsonArray("to"), scale, centerX, minY, centerZ);
            if (cube.has("origin")) {
                scaleArray(cube.getAsJsonArray("origin"), scale, centerX, minY, centerZ);
            }
        }
        JsonArray groups = bbmodel.getAsJsonArray("groups");
        if (groups != null) {
            for (var group : groups) {
                JsonObject obj = group.getAsJsonObject();
                if (obj.has("origin")) {
                    scaleArray(obj.getAsJsonArray("origin"), scale, centerX, minY, centerZ);
                }
            }
        }
    }

    private static void scaleArray(JsonArray array, double scale,
                                   double centerX, double minY, double centerZ) {
        array.set(0, new com.google.gson.JsonPrimitive(
                (array.get(0).getAsDouble() - centerX) * scale));
        array.set(1, new com.google.gson.JsonPrimitive(
                (array.get(1).getAsDouble() - minY) * scale));
        array.set(2, new com.google.gson.JsonPrimitive(
                (array.get(2).getAsDouble() - centerZ) * scale));
    }
}
