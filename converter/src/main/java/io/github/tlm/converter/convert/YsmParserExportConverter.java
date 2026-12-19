package io.github.tlm.converter.convert;

import com.google.gson.Gson;
import com.google.gson.GsonBuilder;
import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import io.github.tlm.converter.bedrock.BedrockAnimation;
import io.github.tlm.converter.bedrock.BedrockGeometry;

import java.io.IOException;
import java.io.Reader;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.stream.Stream;

/** Converts a YSMParser export into a BetterModel model and a TLM Gecko animation sidecar. */
public final class YsmParserExportConverter {

    private static final Gson GSON = new GsonBuilder().disableHtmlEscaping().create();
    private static final Gson PRETTY = new GsonBuilder().disableHtmlEscaping().setPrettyPrinting().create();

    private YsmParserExportConverter() {
    }

    /** CLI entry point: {@code <exportDir> <outputDir> [modelName]}. */
    public static void main(String[] args) throws IOException {
        if (args.length < 2 || args.length > 3) {
            System.err.println("用法: ModelPackConverter --ysm <YSMParser导出目录> <输出目录> [模型名]");
            System.exit(2);
        }
        Path input = Path.of(args[0]);
        Path output = Path.of(args[1]);
        String modelName = args.length == 3 ? args[2] : input.getFileName().toString();
        Result result = convert(input, output, modelName);
        System.out.println("[YSM转换] 模型: " + result.modelFile());
        System.out.println("[YSM转换] 动画: " + result.animationCount() + " 个，输出 " + result.animationFile());
        if (result.controllerCount() > 0) {
            System.out.println("[YSM转换] 注意: " + result.controllerCount()
                    + " 个 YSM 动画控制器未转换。插件会保留动画数据，但不会执行原控制器的状态切换逻辑。");
        }
        if (result.modAnimationCount() > 0) {
            System.out.println("[YSM转换] 注意: 检测到 " + result.modAnimationCount()
                    + " 个动画引用其他模组行为。动画会导出，但对应游戏状态/变量未必由插件提供。");
        }
    }

    public static Result convert(Path input, Path output, String modelName) throws IOException {
        Path geometryFile = input.resolve("models").resolve("main.json");
        Path textureFile = input.resolve("textures").resolve("default.png");
        if (!Files.isRegularFile(geometryFile)) {
            throw new IOException("缺少 YSMParser 主模型: " + geometryFile);
        }
        if (!Files.isRegularFile(textureFile)) {
            throw new IOException("缺少 YSMParser 默认贴图: " + textureFile);
        }

        JsonObject geometryJson = readJson(geometryFile);
        BedrockGeometry geometry;
        try {
            geometry = BedrockGeometry.parse(geometryJson);
        } catch (RuntimeException error) {
            throw new IOException("主模型不是可转换的 Bedrock 几何体: " + error.getMessage(), error);
        }

        AnimationData animationData = readAnimations(input.resolve("animations"));
        List<BedrockAnimation> animations = new ArrayList<>(animationData.parsed().values());
        // TLM evaluates these animations through its Gecko sidecar. Embedding the same clips
        // in BetterModel would enable a second animation driver on the same bone hierarchy.
        BbModelWriter writer = new BbModelWriter(modelName, geometry, Files.readAllBytes(textureFile),
                List.of(), ModelPackConverter.DEFAULT_MAID_ANIMATIONS).withHandItems();
        JsonObject bbmodel = writer.write();

        Files.createDirectories(output);
        Path modelFile = output.resolve("model.bbmodel");
        Path animationFile = output.resolve("gecko.json");
        Files.writeString(modelFile, GSON.toJson(bbmodel), StandardCharsets.UTF_8);
        JsonObject sidecar = new JsonObject();
        sidecar.add("animations", animationData.raw());
        Files.writeString(animationFile, PRETTY.toJson(sidecar), StandardCharsets.UTF_8);

        int controllers = countJsonFiles(input.resolve("controller"));
        return new Result(modelFile, animationFile, animations.size(), controllers,
                animationData.modAnimationCount());
    }

    private static AnimationData readAnimations(Path directory) throws IOException {
        Map<String, BedrockAnimation> parsed = new LinkedHashMap<>();
        JsonObject rawAnimations = new JsonObject();
        int modAnimationCount = 0;
        if (!Files.isDirectory(directory)) {
            return new AnimationData(parsed, rawAnimations, modAnimationCount);
        }
        try (Stream<Path> files = Files.walk(directory)) {
            for (Path file : files.filter(Files::isRegularFile)
                    .filter(path -> path.getFileName().toString().endsWith(".json"))
                    .sorted(Comparator.comparing(path -> directory.relativize(path).toString()))
                    .toList()) {
                JsonObject root = readJson(file);
                for (BedrockAnimation animation : BedrockAnimation.parseFile(root)) {
                    parsed.remove(animation.name());
                    parsed.put(animation.name(), animation);
                }
                JsonObject animations = root.getAsJsonObject("animations");
                if (animations == null) {
                    continue;
                }
                for (Map.Entry<String, JsonElement> entry : animations.entrySet()) {
                    rawAnimations.add(entry.getKey(), entry.getValue().deepCopy());
                    if (referencesExternalMod(entry.getKey(), entry.getValue())) {
                        modAnimationCount++;
                    }
                }
            }
        }
        return new AnimationData(parsed, rawAnimations, modAnimationCount);
    }

    private static boolean referencesExternalMod(String animationName, JsonElement animation) {
        String text = animationName + ' ' + animation;
        return text.contains("parcool:") || text.contains("swem:") || text.contains("slashblade:")
                || text.contains("tac:") || text.contains("carryon:");
    }

    private static int countJsonFiles(Path directory) throws IOException {
        if (!Files.isDirectory(directory)) {
            return 0;
        }
        try (Stream<Path> files = Files.walk(directory)) {
            return (int) files.filter(Files::isRegularFile)
                    .filter(path -> path.getFileName().toString().endsWith(".json"))
                    .count();
        }
    }

    private static JsonObject readJson(Path file) throws IOException {
        try (Reader reader = Files.newBufferedReader(file, StandardCharsets.UTF_8)) {
            JsonElement parsed = JsonParser.parseReader(reader);
            if (!parsed.isJsonObject()) {
                throw new IOException("JSON 根节点不是对象: " + file.getFileName());
            }
            return parsed.getAsJsonObject();
        } catch (RuntimeException error) {
            throw new IOException("JSON 解析失败 " + file.getFileName() + ": " + error.getMessage(), error);
        }
    }

    private record AnimationData(Map<String, BedrockAnimation> parsed, JsonObject raw, int modAnimationCount) {
    }

    public record Result(Path modelFile, Path animationFile, int animationCount,
                         int controllerCount, int modAnimationCount) {
    }
}
