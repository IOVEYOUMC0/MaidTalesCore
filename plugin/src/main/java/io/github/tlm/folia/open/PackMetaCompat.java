package io.github.tlm.folia.open;

import java.nio.charset.StandardCharsets;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * 1.21.5～1.21.8 按服务端使用单值 pack_format；从 1.21.9 起使用版本范围。
 * 只为内置附魔包重写 pack.mcmeta，其余资源原样释放。
 */
final class PackMetaCompat {

    private static final Pattern DESCRIPTION = Pattern.compile(
            "\"description\"\\s*:\\s*\"((?:[^\"\\\\]|\\\\.)*)\"");

    private PackMetaCompat() {
    }

    static byte[] adapt(String relativePath, byte[] bundled) {
        if (!"pack.mcmeta".equals(relativePath)) {
            return bundled;
        }
        String text = new String(bundled, StandardCharsets.UTF_8);
        if (!text.contains("min_format")) {
            return bundled;
        }
        Matcher matcher = DESCRIPTION.matcher(text);
        String description = matcher.find() ? matcher.group(1) : "MaidTalesCore built-in data";
        String compatible = metadata(description, minecraftVersion());
        return compatible.getBytes(StandardCharsets.UTF_8);
    }

    static String metadata(String description, String version) {
        int format = switch (version == null ? "" : version) {
            case "1.21.5" -> 71;
            case "1.21.6" -> 80;
            case "1.21.7", "1.21.8" -> 81;
            default -> 0;
        };
        if (format == 0) return modern(description);
        return "{\n"
                + "  \"pack\": {\n"
                + "    \"description\": \"" + description + "\",\n"
                + "    \"pack_format\": " + format + "\n"
                + "  }\n"
                + "}\n";
    }

    private static String modern(String description) {
        return "{\n"
                + "  \"pack\": {\n"
                + "    \"description\": \"" + description + "\",\n"
                + "    \"min_format\": 88,\n"
                + "    \"max_format\": 129\n"
                + "  }\n"
                + "}\n";
    }

    private static String minecraftVersion() {
        try {
            String version = io.papermc.paper.ServerBuildInfo.buildInfo().minecraftVersionId();
            if (version != null && !version.isBlank()) {
                return version;
            }
        } catch (Throwable ignored) {
            // 非 Paper 或早期 bootstrap 阶段，退回 Bukkit。
        }
        try {
            return org.bukkit.Bukkit.getMinecraftVersion();
        } catch (Throwable ignored) {
            return null;
        }
    }
}
