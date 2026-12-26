package io.github.tlm.folia.open;

import org.bukkit.configuration.file.YamlConfiguration;
import org.bukkit.plugin.Plugin;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.stream.IntStream;

record PackLayout(int size, List<Integer> content, int previous, int models, int sounds, int next) {
    private static final Set<String> ACTIONS = Set.of("previous", "models", "sounds", "next");

    static PackLayout load(Plugin plugin) {
        var file = new java.io.File(plugin.getDataFolder(), "gui.yml");
        try {
            if (!file.exists()) plugin.saveResource("gui.yml", false);
            var config = YamlConfiguration.loadConfiguration(file);
            var legend = config.getConfigurationSection("packs.legend");
            if (legend == null) throw new IllegalArgumentException("packs.legend");
            var keys = new HashMap<Character, String>();
            for (String key : legend.getKeys(false)) {
                if (key.length() != 1) throw new IllegalArgumentException(key);
                keys.put(key.charAt(0), legend.getString(key));
            }
            return parse(config.getStringList("packs.layout"), keys);
        } catch (RuntimeException invalid) {
            plugin.getLogger().warning("[GUI] packs 布局无效，使用默认布局：" + invalid);
            return new PackLayout(54, IntStream.range(0, 45).boxed().toList(), 45, 48, 50, 53);
        }
    }

    static PackLayout parse(List<String> rows, Map<Character, String> legend) {
        if (rows.isEmpty() || rows.size() > 6) throw new IllegalArgumentException("packs.layout");
        var slots = new ArrayList<Integer>();
        var controls = new HashMap<String, Integer>();
        for (int row = 0; row < rows.size(); row++) {
            String line = rows.get(row);
            if (line.length() != 9) throw new IllegalArgumentException(line);
            for (int col = 0; col < 9; col++) {
                char ch = line.charAt(col);
                if (ch == '.') continue;
                String key = legend.get(ch);
                int slot = row * 9 + col;
                if ("content".equals(key)) slots.add(slot);
                else if (key == null || !ACTIONS.contains(key) || controls.put(key, slot) != null) {
                    throw new IllegalArgumentException(String.valueOf(ch));
                }
            }
        }
        if (slots.isEmpty() || !controls.keySet().equals(ACTIONS)) throw new IllegalArgumentException("packs.legend");
        return new PackLayout(rows.size() * 9, List.copyOf(slots), controls.get("previous"),
                controls.get("models"), controls.get("sounds"), controls.get("next"));
    }
}
