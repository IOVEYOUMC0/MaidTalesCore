package io.github.tlm.folia.open;

import net.kyori.adventure.text.Component;
import org.bukkit.configuration.file.YamlConfiguration;
import org.bukkit.plugin.Plugin;

import java.nio.file.Files;
import java.util.Map;

final class Messages {

    private static final Map<String, String> DEFAULTS = Map.ofEntries(
            Map.entry("packs.title", "资源包管理"),
            Map.entry("packs.model", "模型包"),
            Map.entry("packs.sound", "声音包"),
            Map.entry("packs.enabled", "已启用"),
            Map.entry("packs.disabled", "已停用"),
            Map.entry("packs.enable-next", "待启用 · 完整重启后生效"),
            Map.entry("packs.disable-next", "待停用 · 完整重启后生效"),
            Map.entry("packs.toggle", "点击切换下次启动的状态"),
            Map.entry("packs.keep-reimu", "保留博丽灵梦作为女仆默认外观"),
            Map.entry("packs.previous", "上一页"),
            Map.entry("packs.next", "下一页"),
            Map.entry("packs.saved", "配置已保存，完整重启后生效。"),
            Map.entry("packs.error", "无法读取或保存资源包设置，请查看服务端日志。"),
            Map.entry("packs.player-only", "请在游戏内打开资源包管理界面。"),
            Map.entry("command.description", "MaidTalesCore 管理命令"),
            Map.entry("command.permission", "管理资源包与重载模型"),
            Map.entry("command.no-permission", "没有权限。"),
            Map.entry("command.usage", "用法：/tlmlib <packs|reload>"),
            Map.entry("command.reload-start", "正在重新释放模型与 runtime..."),
            Map.entry("command.reload-complete", "MaidTalesCore 重载完成："),
            Map.entry("command.model-reload-failed", "BetterModel 重载失败（模型文件已重新释放，请重启服务器）："),
            Map.entry("command.reload-failed", "资产安装失败。请查看服务端日志。"));

    private final YamlConfiguration config;

    Messages(Plugin plugin) {
        var file = plugin.getDataFolder().toPath().resolve("messages.yml");
        if (!Files.exists(file)) {
            plugin.saveResource("messages.yml", false);
        }
        config = YamlConfiguration.loadConfiguration(file.toFile());
    }

    String raw(String key) {
        return config.getString(key, DEFAULTS.getOrDefault(key, key));
    }

    Component component(String key) {
        String value = raw(key);
        if (key.startsWith("packs.") && value.equals(DEFAULTS.get(key))) {
            return Component.translatable("maidtales." + key).fallback(value);
        }
        return Component.text(value);
    }
}
