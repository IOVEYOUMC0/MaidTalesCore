package io.github.tlm.folia.open;

import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import io.github.tlm.folia.api.TLMContentContract;
import org.bukkit.configuration.InvalidConfigurationException;
import org.bukkit.plugin.Plugin;

import java.io.IOException;
import java.io.InputStreamReader;
import java.net.URI;
import java.nio.charset.StandardCharsets;
import java.nio.file.FileSystem;
import java.nio.file.FileSystems;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.util.Collections;
import java.util.Set;
import java.util.regex.Pattern;
import java.util.stream.Stream;

/**
 * 把打进 jar 的资产释放到三个目标：
 *
 * <ul>
 *   <li>{@code content/} → {@code CraftEngine/resources/touhou_little_maid/}；</li>
 *   <li>{@code models/}  → {@code BetterModel/models/touhou_little_maid/}；</li>
 *   <li>{@code runtime/} → 本插件数据目录下的 {@code runtime/}（A 通过数据契约读取）。</li>
 * </ul>
 *
 * <p>靠版本戳文件判断是否需要重新释放：插件版本变化才覆盖，这样服主对释放出来的
 * YAML 做的调整在同一版本内不会被冲掉。{@code protocol.txt} 每次启动都会刷新。
 */
public final class AssetsInstaller {

    private static volatile Set<String> soundPackIds = SoundAssetFilter.DIRECTORIES.keySet();
    private static final String SCROLL_TOOLTIP = "tooltips.touhou_little_maid.fox_scroll.red";
    private static final String LANGUAGE_PATH = "resourcepack/assets/touhou_little_maid/lang";
    private static final String STAMP_FILE = ".open-version";

    private AssetsInstaller() {
    }

    static Set<String> soundPackIds() {
        return soundPackIds;
    }

    public static void install(Plugin plugin) {
        install(plugin, false);
    }

    /**
     * @param force 为 true 时模型/runtime 即使版本号相同也重新释放；用于 /tlmlib reload 修复缺失/损坏的模型贴图。
     */
    public static synchronized void install(Plugin plugin, boolean force) {
        installChecked(plugin, force);
    }

    static synchronized boolean installChecked(Plugin plugin, boolean force) {
        Path pluginsDir = plugin.getDataFolder().toPath().getParent();
        String version = plugin.getPluginMeta().getVersion();

        Path models = ModelAssetFilter.modelPath(plugin);
        Path runtime = plugin.getDataFolder().toPath().resolve(TLMContentContract.RUNTIME_DIR);
        Set<String> disabledPacks;
        Set<String> disabledSounds;
        try {
            // 强制修复只使用已发布的选择，不能把上次安装失败的配置误记为已生效。
            if (force) {
                disabledPacks = PackSettings.applied(runtime, PackSettings.Kind.MODEL);
                disabledSounds = PackSettings.applied(runtime, PackSettings.Kind.SOUND);
            } else {
                try {
                    var config = PackSettings.load(plugin);
                    disabledPacks = PackSettings.disabled(config, PackSettings.Kind.MODEL);
                    disabledSounds = PackSettings.disabled(config, PackSettings.Kind.SOUND);
                } catch (IOException | InvalidConfigurationException error) {
                    plugin.getLogger().warning("[资产] 读取 model-assets.yml 失败：" + error.getMessage());
                    disabledPacks = PackSettings.applied(runtime, PackSettings.Kind.MODEL);
                    disabledSounds = PackSettings.applied(runtime, PackSettings.Kind.SOUND);
                }
            }
            ModelAssetFilter.Selection selection = ModelAssetFilter.apply(plugin, models, disabledPacks);
            Path content = pluginsDir.resolve("CraftEngine/resources/touhou_little_maid");
            installContent(plugin, content, version, selection, disabledSounds);
            copyTree(plugin, "models", models, version, false, true, force, selection, Set.of());
            copyTree(plugin, "runtime", runtime, version, false, true, force, selection, Set.of());
            // 新的声音事件和客户端资源包在完整启动时一并生效。
            if (!force) {
                soundPackIds = ImportedSoundPacks.install(plugin.getDataFolder().toPath(), content, runtime,
                        disabledSounds, plugin.getLogger());
                PackSettings.writeApplied(runtime, PackSettings.Kind.MODEL, disabledPacks);
            }
            writeProtocol(runtime);
            return true;
        } catch (IOException | RuntimeException error) {
            plugin.getLogger().log(java.util.logging.Level.SEVERE, "[资产] 安装失败", error);
            return false;
        }
    }

    private static void installContent(Plugin plugin, Path content, String version,
                                       ModelAssetFilter.Selection selection, Set<String> disabledSounds) throws IOException {
        Path parked = plugin.getDataFolder().toPath().resolve("disabled-sounds");
        try (var source = plugin.getResource("content/resourcepack/assets/touhou_little_maid/sounds.json")) {
            if (source == null) {
                throw new IOException("Missing bundled sounds.json");
            }
            SoundAssetFilter.moveAudio(content, parked, disabledSounds);
            copyTree(plugin, "content", content, version, true, false, false, selection, disabledSounds);
            var bundled = JsonParser.parseReader(new InputStreamReader(source, StandardCharsets.UTF_8)).getAsJsonObject();
            SoundAssetFilter.updateIndex(content, parked, disabledSounds, bundled);
        }
    }

    private static void copyTree(Plugin plugin, String jarPrefix, Path target, String version,
                                 boolean copyMissingWhenCurrent, boolean overwriteWhenCurrent, boolean force,
                                 ModelAssetFilter.Selection selection, Set<String> disabledSounds) throws IOException {
        Path stamp = target.resolve(STAMP_FILE);
        boolean current = false;
        if (!force && Files.isRegularFile(stamp)) {
            try {
                if (version.equals(Files.readString(stamp).trim())) {
                    current = true;
                    if (!copyMissingWhenCurrent && !overwriteWhenCurrent) {
                        plugin.getLogger().info("[资产] " + jarPrefix + " 已是当前版本，跳过释放。");
                        return;
                    }
                }
            } catch (IOException ignored) {
                // 戳文件读不出来就当作需要重新释放
            }
        }

        URI jarUri = locateJar(plugin);
        if (jarUri == null) {
            throw new IOException("Cannot locate content plugin JAR for " + jarPrefix);
        }

        int count = 0;
        try (FileSystem jar = FileSystems.newFileSystem(jarUri, Collections.emptyMap())) {
            Path source = jar.getPath("/" + jarPrefix);
            if (!Files.isDirectory(source)) {
                throw new IOException("Missing bundled asset tree " + jarPrefix);
            }
            Files.createDirectories(target);
            JsonObject legacyTooltips = current && "content".equals(jarPrefix)
                    ? legacyScrollTooltips(plugin) : new JsonObject();
            Path runtimeManifest = "runtime".equals(jarPrefix) ? source.resolve("tlm_models.json") : null;
            if (runtimeManifest != null && !Files.isRegularFile(runtimeManifest)) {
                throw new IOException("Missing bundled runtime model manifest");
            }
            try (Stream<Path> walk = Files.walk(source)) {
                for (Path entry : (Iterable<Path>) walk::iterator) {
                    Path relative = source.relativize(entry);
                    Path destination = target.resolve(relative.toString());
                    if (Files.isDirectory(entry)) {
                        Files.createDirectories(destination);
                    } else {
                        if ("content".equals(jarPrefix) && SoundAssetFilter.excluded(relative.toString(), disabledSounds)) {
                            continue;
                        }
                        if ("content".equals(jarPrefix) && relative.getParent() != null
                                && ClientResources.GUI_LANG.equals(relative.getParent().toString())) {
                            ClientResources.installLanguage(entry, target);
                            continue;
                        }
                        if ("content".equals(jarPrefix) && ChestLootConfig.PATH.equals(relative.toString())
                                && ChestLootConfig.migrateLegacy(entry, destination)) {
                            continue;
                        }
                        if (current && copyMissingWhenCurrent && !overwriteWhenCurrent && Files.exists(destination)) {
                            if (relative.getParent() != null && LANGUAGE_PATH.equals(relative.getParent().toString())) {
                                migrateScrollTooltip(legacyTooltips, entry, destination);
                                ClientResources.mergeSubtitles(entry, destination);
                            }
                            continue;
                        }
                        Files.createDirectories(destination.getParent());
                        if (selection != null && "models".equals(jarPrefix)
                                && selection.excludedFiles().contains(relative.toString())) {
                            continue;
                        }
                        if (entry.equals(runtimeManifest)
                                || ("runtime".equals(jarPrefix) && TLMContentContract.PROTOCOL_FILE.equals(relative.toString()))) {
                            continue;
                        }
                        Files.copy(entry, destination, StandardCopyOption.REPLACE_EXISTING);
                        count++;
                    }
                }
            }
            if ("content".equals(jarPrefix)) {
                GarageKitAssets.install(jar.getPath("/"), target, selection);
                ClientResources.migrateExtraLanguages(source, target, plugin.getLogger());
                try {
                    ClientResources.retireDialoguePack(source, target);
                } catch (IOException error) {
                    plugin.getLogger().warning("[资产] 保留旧气泡配置：" + error.getMessage());
                }
            }
            if (runtimeManifest != null) {
                PackSettings.write(target.resolve("tlm_models.json"), selection.manifest().toString());
                count++;
            }
            if (!current) {
                Files.writeString(stamp, version);
            }
            plugin.getLogger().info("[资产] 已释放 " + count + " 个文件 -> " + target);
        } catch (IOException e) {
            throw new IOException("Asset installation failed for " + jarPrefix + " at " + target, e);
        }
    }

    private static JsonObject legacyScrollTooltips(Plugin plugin) throws IOException {
        try (var resource = plugin.getResource("red-fox-scroll-legacy.json")) {
            return resource == null ? new JsonObject()
                    : JsonParser.parseReader(new InputStreamReader(resource, StandardCharsets.UTF_8)).getAsJsonObject();
        }
    }

    private static void migrateScrollTooltip(JsonObject legacy, Path source, Path destination) throws IOException {
        var oldValue = legacy.get(source.getFileName().toString());
        if (oldValue == null || !Files.isRegularFile(destination)) {
            return;
        }
        String installed = Files.readString(destination);
        Pattern oldEntry = Pattern.compile("(\"" + Pattern.quote(SCROLL_TOOLTIP) + "\"\\s*:\\s*)"
                + Pattern.quote(oldValue.toString()));
        var match = oldEntry.matcher(installed);
        if (!match.find()) {
            return;
        }
        try (var reader = Files.newBufferedReader(source)) {
            var value = JsonParser.parseReader(reader).getAsJsonObject().get(SCROLL_TOOLTIP);
            if (value != null && !value.equals(oldValue)) {
                Path temp = Files.createTempFile(destination.getParent(), ".scroll-lang-", ".tmp");
                try {
                    Files.writeString(temp, installed.substring(0, match.end(1)) + value + installed.substring(match.end()));
                    Files.move(temp, destination, StandardCopyOption.REPLACE_EXISTING, StandardCopyOption.ATOMIC_MOVE);
                } finally {
                    Files.deleteIfExists(temp);
                }
            }
        }
    }

    private static void writeProtocol(Path runtime) throws IOException {
        PackSettings.write(runtime.resolve(TLMContentContract.PROTOCOL_FILE), TLMContentContract.PROTOCOL_VERSION);
    }

    /** 定位本插件自身的 jar，用于以 zip 文件系统遍历内部目录。 */
    private static URI locateJar(Plugin plugin) {
        try {
            var location = plugin.getClass().getProtectionDomain().getCodeSource().getLocation();
            return URI.create("jar:" + location.toURI());
        } catch (Exception e) {
            return null;
        }
    }
}
