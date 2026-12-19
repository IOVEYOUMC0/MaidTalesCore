package io.github.tlm.folia.open;

import java.nio.charset.StandardCharsets;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * 1.21.5~1.21.9 的数据包元数据兼容。
 *
 * <p>新版本数据包允许用 {@code min_format}/{@code max_format} 描述支持范围，而 1.21.5
 * 仍要求顶层 {@code pack_format}。这里只为旧版本重写这一份白名单文件，其余资源原样释放。</p>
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
        String compatible = legacyMetadata(minecraftVersion()) ? legacy(description) : modern(description);
        return compatible.getBytes(StandardCharsets.UTF_8);
    }

    private static String legacy(String description) {
        return "{\n"
                + "  \"pack\": {\n"
                + "    \"description\": \"" + description + "\",\n"
                + "    \"pack_format\": 71\n"
                + "  }\n"
                + "}\n";
    }

    private static String modern(String description) {
        return "{\n"
                + "  \"pack\": {\n"
                + "    \"description\": \"" + description + "\",\n"
                + "    \"min_format\": 88,\n"
                + "    \"max_format\": 121\n"
                + "  }\n"
                + "}\n";
    }

    private static boolean legacyMetadata(String version) {
        if (version == null) {
            return false;
        }
        if (!version.startsWith("1.21.")) {
            return false;
        }
        String[] parts = version.split("\\.");
        if (parts.length < 3) {
            return false;
        }
        try {
            return Integer.parseInt(parts[2]) < 10;
        } catch (NumberFormatException ignored) {
            return false;
        }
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
