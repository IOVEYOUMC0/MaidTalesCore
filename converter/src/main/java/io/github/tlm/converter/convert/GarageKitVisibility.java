package io.github.tlm.converter.convert;

import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import io.github.tlm.molang.Expr;
import io.github.tlm.molang.MolangContext;
import io.github.tlm.molang.MolangParser;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.util.HashMap;
import java.util.HashSet;
import java.util.Locale;
import java.util.Map;
import java.util.Set;

/** 图标使用满血、站立状态的初始帧。隐藏父组会在遍历模型树时跳过所有子模型。 */
final class GarageKitVisibility extends MolangContext {
    private final Map<String, Double> variables = new HashMap<>();
    private final Set<String> hidden = new HashSet<>();

    static Set<String> hidden(JsonObject entry, byte[] gecko) throws IOException {
        var pose = new GarageKitVisibility();
        if (entry.has("hidden_bones")) {
            for (var name : entry.getAsJsonArray("hidden_bones")) {
                pose.hidden.add(name.getAsString().toLowerCase(Locale.ROOT));
            }
        }
        if (gecko.length != 0 && (!entry.has("gecko") || entry.get("gecko").getAsBoolean())) {
            var animations = JsonParser.parseString(new String(gecko, StandardCharsets.UTF_8))
                    .getAsJsonObject().getAsJsonObject("animations");
            if (animations == null) return pose.hidden;
            var aliases = entry.has("bone_aliases") ? entry.getAsJsonObject("bone_aliases") : new JsonObject();
            for (int i = 0; i < 8; i++) pose.sample(animations.getAsJsonObject("pre_parallel" + i), aliases);
            pose.sample(animations.getAsJsonObject("idle"), aliases);
            for (int i = 0; i < 8; i++) pose.sample(animations.getAsJsonObject("parallel" + i), aliases);
        }
        return pose.hidden;
    }

    private void sample(JsonObject animation, JsonObject aliases) {
        if (animation == null) return;
        if (animation.has("timeline")) {
            for (var frame : animation.getAsJsonObject("timeline").entrySet()) {
                if (Double.parseDouble(frame.getKey()) != 0) continue;
                var value = frame.getValue();
                if (value.isJsonArray()) value.getAsJsonArray().forEach(this::evalValue);
                else evalValue(value);
            }
        }
        if (!animation.has("bones")) return;
        double weight = animation.has("blend_weight") ? evalValue(animation.get("blend_weight")) : 1;
        if (weight <= 0) return;
        for (var bone : animation.getAsJsonObject("bones").entrySet()) {
            JsonElement scale = bone.getValue().getAsJsonObject().get("scale");
            if (scale == null) continue;
            while (scale.isJsonObject()) {
                JsonObject frames = scale.getAsJsonObject();
                if (frames.has("post")) scale = frames.get("post");
                else if (frames.has("pre")) scale = frames.get("pre");
                else if (frames.has("vector")) scale = frames.get("vector");
                else scale = frames.entrySet().stream()
                        .min(java.util.Comparator.comparingDouble(e -> Double.parseDouble(e.getKey())))
                        .orElseThrow().getValue();
            }
            int zeros = 0;
            if (scale.isJsonArray()) {
                for (var axis : scale.getAsJsonArray()) if (1 + (evalValue(axis) - 1) * weight == 0) zeros++;
            } else if (1 + (evalValue(scale) - 1) * weight == 0) zeros = 3;
            if (zeros >= 2) {
                String name = bone.getKey().toLowerCase(Locale.ROOT);
                hidden.add(aliases.has(name) ? aliases.get(name).getAsString().toLowerCase(Locale.ROOT) : name);
            }
        }
    }

    private double evalValue(JsonElement value) {
        return value.getAsJsonPrimitive().isNumber() ? value.getAsDouble()
                : evaluate(MolangParser.parse(value.getAsString()));
    }

    @Override public double getVariable(String name) { return variables.getOrDefault(name, 0d); }
    @Override public boolean hasVariable(String name) { return variables.containsKey(name); }
    @Override public void setVariable(String name, double value) { variables.put(name, value); }
    @Override public double call(String path, Expr[] args, String member) { return resolve(path); }
    @Override public double resolve(String path) {
        return switch (path) {
            case "query.health", "query.max_health" -> 20;
            case "query.is_alive", "query.is_on_ground", "ysm.is_maid" -> 1;
            default -> 0;
        };
    }
}
