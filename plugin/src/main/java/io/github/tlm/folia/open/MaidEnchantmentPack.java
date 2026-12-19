package io.github.tlm.folia.open;

import java.io.IOException;
import java.io.InputStream;
import java.nio.charset.StandardCharsets;
import java.nio.file.AtomicMoveNotSupportedException;
import java.nio.file.Files;
import java.nio.file.LinkOption;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.nio.file.attribute.BasicFileAttributes;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.HexFormat;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.TreeMap;

/**
 * 手写附魔数据包的释放逻辑（纯 {@code java.nio}，不依赖 Paper/Bukkit，可在无服务器环境单测）。
 *
 * <p>数据包内容是随 jar 打包的静态 JSON：包元数据、三个 TLM 附魔（description 用模组原翻译键，
 * 并带英文 fallback）、空 gohei 可附魔标签，以及三个原版附魔分配标签。释放时只处理
 * {@link #FILES} 白名单，不遍历 jar 目录，避免把意外文件或目录结构带进服主数据目录。</p>
 *
 * <p>覆盖策略（幂等，服务端每次启动都会执行）：</p>
 * <ul>
 *   <li>目标不存在：写入 jar 内版本，并记录内容哈希；</li>
 *   <li>目标内容与 jar 内一致：保持不动；</li>
 *   <li>目标内容等于上次释放记录里的哈希：说明是旧版本释放且未被修改，允许用新版本覆盖；</li>
 *   <li>其余情况：视为服主修改，保留原文件并放进 {@link Release#preserved()}，绝不覆盖。</li>
 * </ul>
 *
 * <p>释放清单写在数据包同级目录（{@code datapacks/maid_enchantments.manifest}），
 * 用 SHA-256 记录上次由本插件写入的内容，用于区分“旧版本未修改”和“服主修改”。</p>
 *
 * <p>路径安全：释放前逐级检查目标路径（含数据包目录、清单和每个文件）已存在的每一段，
 * 只要命中符号链接或 Windows 目录联接点（junction）就拒绝写入，避免插件数据目录被链接到
 * 外部路径后把文件写到别处。检查与写入之间仍存在文件系统竞态窗口，这里按防御性检查处理，
 * 不宣称为并发安全的沙箱。</p>
 */
public final class MaidEnchantmentPack {

    /** 注册到 Paper 的数据包名；同名数据包会覆盖旧释放目录的发现结果。 */
    public static final String PACK_NAME = "maid_enchantments";

    /** 允许释放到数据包目录的相对路径白名单；jar 内其余内容一律不处理。 */
    public static final List<String> FILES = List.of(
            "pack.mcmeta",
            "data/touhou_little_maid/enchantment/impeding.json",
            "data/touhou_little_maid/enchantment/speedy.json",
            "data/touhou_little_maid/enchantment/enders_ender.json",
            "data/touhou_little_maid/tags/item/gohei_enchantable.json",
            "data/touhou_little_maid/tags/item/maid_tamed_item.json",
            "data/touhou_little_maid/tags/block/snack_cabinet_full.json",
            "data/touhou_little_maid/tags/block/snack_cabinet_half.json",
            "data/minecraft/tags/enchantment/non_treasure.json",
            "data/minecraft/tags/enchantment/treasure.json",
            "data/minecraft/tags/enchantment/tradeable.json");

    static final String MANIFEST_NAME = PACK_NAME + ".manifest";
    private static final String MANIFEST_HEADER =
            "# MaidTalesCore datapack release manifest (sha256 relative-path); 由插件维护，不参与数据包加载";

    private MaidEnchantmentPack() {
    }

    /** jar 内资源读取；返回 null 表示 jar 内缺少该文件。 */
    @FunctionalInterface
    public interface Source {
        InputStream open(String relativePath) throws IOException;
    }

    /**
     * 一次释放的结果。
     *
     * @param directory 数据包目录
     * @param written   新写入的文件数
     * @param updated   旧版本释放且未修改、被新版本覆盖的文件数
     * @param unchanged 与 jar 内一致、无需改动的文件数
     * @param preserved 被服主修改而保留的文件（相对路径）
     * @param missing   jar 内缺失的资源（相对路径）；非空时数据包不完整
     */
    public record Release(Path directory, int written, int updated, int unchanged,
                          List<String> preserved, List<String> missing) {

        /** 白名单文件在 jar 内齐全，可以把数据包交给 Paper 注册。 */
        public boolean usable() {
            return missing.isEmpty();
        }
    }

    /** 数据包释放目录：{@code <插件数据目录>/datapacks/maid_enchantments/}。 */
    public static Path packDirectory(Path dataDirectory) {
        return dataDirectory.resolve("datapacks").resolve(PACK_NAME);
    }

    static Path manifestFile(Path dataDirectory) {
        return dataDirectory.resolve("datapacks").resolve(MANIFEST_NAME);
    }

    /** 白名单文件相对路径（不可变副本，供注册与测试核对）。 */
    public static List<String> bundledFiles() {
        return FILES;
    }

    /**
     * 把 jar 内白名单文件释放到 {@link #packDirectory(Path)}；必须在数据包发现注册前调用。
     * 重复调用幂等，只会在内容变化时写盘。
     *
     * @param dataDirectory 插件数据目录（BootstrapContext#getDataDirectory）
     * @param source        按相对路径读取 jar 内资源；文件不存在时返回 null
     * @throws IOException 路径经过符号链接/联接点，或文件系统写入失败
     */
    public static Release release(Path dataDirectory, Source source) throws IOException {
        Path packDir = packDirectory(dataDirectory).toAbsolutePath().normalize();
        Path manifestPath = manifestFile(dataDirectory).toAbsolutePath().normalize();
        // 释放前先拒绝已存在的链接祖先：createDirectories 会跟随链接把目录建到目标路径去。
        rejectLinkedPath(packDir);
        rejectLinkedPath(manifestPath);
        Files.createDirectories(packDir);
        rejectLinkedPath(packDir);
        Map<String, String> previousManifest = readManifest(manifestPath);
        Map<String, String> nextManifest = new TreeMap<>();
        int written = 0;
        int updated = 0;
        int unchanged = 0;
        List<String> preserved = new ArrayList<>();
        List<String> missing = new ArrayList<>();
        for (String relative : FILES) {
            byte[] bundled;
            try (InputStream in = source.open(relative)) {
                if (in == null) {
                    missing.add(relative);
                    // jar 内缺失时保留清单里的旧哈希，下次打包修复后仍按“未修改”判断。
                    String previous = previousManifest.get(relative);
                    if (previous != null) {
                        nextManifest.put(relative, previous);
                    }
                    continue;
                }
                bundled = in.readAllBytes();
                bundled = PackMetaCompat.adapt(relative, bundled);
            }
            Path target = packDir.resolve(relative).normalize();
            if (!target.startsWith(packDir)) {
                throw new IOException("数据包白名单路径越界: " + relative);
            }
            // 目标自身或任一已存在祖先被链接时拒绝：读取/覆盖都会跑到插件数据目录之外。
            rejectLinkedPath(target);
            String bundledHash = sha256(bundled);
            if (Files.isRegularFile(target)) {
                byte[] current = Files.readAllBytes(target);
                if (Arrays.equals(current, bundled)) {
                    unchanged++;
                    nextManifest.put(relative, bundledHash);
                    continue;
                }
                String previousHash = previousManifest.get(relative);
                if (previousHash != null && previousHash.equals(sha256(current))) {
                    // 旧版本释放、服主未修改：允许用新版本覆盖。
                    writeViaTemporaryFile(target, bundled);
                    updated++;
                    nextManifest.put(relative, bundledHash);
                    continue;
                }
                // 来源无法证明是本插件释放（或已被修改）：保留并报告，不覆盖。
                preserved.add(relative);
                if (previousHash != null) {
                    nextManifest.put(relative, previousHash);
                }
                continue;
            }
            writeViaTemporaryFile(target, bundled);
            written++;
            nextManifest.put(relative, bundledHash);
        }
        writeManifest(manifestPath, nextManifest);
        return new Release(packDir, written, updated, unchanged,
                List.copyOf(preserved), List.copyOf(missing));
    }

    /** 读取释放清单（{@code sha256 相对路径}，每行一条）；缺失或格式不对的行忽略。 */
    static Map<String, String> readManifest(Path file) throws IOException {
        Map<String, String> entries = new LinkedHashMap<>();
        if (!Files.isRegularFile(file)) {
            return entries;
        }
        for (String line : Files.readAllLines(file, StandardCharsets.UTF_8)) {
            String trimmed = line.trim();
            if (trimmed.isEmpty() || trimmed.startsWith("#")) {
                continue;
            }
            int separator = trimmed.indexOf(' ');
            if (separator <= 0 || separator == trimmed.length() - 1) {
                continue;
            }
            entries.put(trimmed.substring(separator + 1).trim(), trimmed.substring(0, separator));
        }
        return entries;
    }

    private static void writeManifest(Path file, Map<String, String> entries) throws IOException {
        List<String> lines = new ArrayList<>(entries.size() + 1);
        lines.add(MANIFEST_HEADER);
        entries.forEach((path, hash) -> lines.add(hash + " " + path));
        writeViaTemporaryFile(file, String.join("\n", lines).getBytes(StandardCharsets.UTF_8));
    }

    /**
     * 先写同目录临时文件再替换目标，避免直接覆盖时留下半截内容。
     * 优先用 {@code ATOMIC_MOVE}；文件系统不支持原子移动时退化为普通
     * {@code REPLACE_EXISTING} 覆盖——此时替换不是原子的，极端中断仍可能留下不完整目标。
     */
    private static void writeViaTemporaryFile(Path target, byte[] content) throws IOException {
        rejectLinkedPath(target);
        Path absolute = target.toAbsolutePath();
        Path parent = absolute.getParent();
        if (parent != null) {
            Files.createDirectories(parent);
        }
        Path temporary = Files.createTempFile(parent, absolute.getFileName().toString() + "-", ".tmp");
        try {
            Files.write(temporary, content);
            try {
                Files.move(temporary, absolute, StandardCopyOption.ATOMIC_MOVE,
                        StandardCopyOption.REPLACE_EXISTING);
            } catch (AtomicMoveNotSupportedException ignored) {
                Files.move(temporary, absolute, StandardCopyOption.REPLACE_EXISTING);
            }
        } finally {
            Files.deleteIfExists(temporary);
        }
    }

    /**
     * 拒绝经过符号链接/Windows 目录联接点的写入路径：逐级检查绝对路径上每一段，含路径自身。
     * 符号链接用 {@link Files#isSymbolicLink} 判定（dangling 链接也会命中）；Windows junction
     * 在 {@code NOFOLLOW_LINKS} 属性里表现为 other，同样拒绝。尚不存在的路径段无法被预先链接
     * （其父级已检查），由后续创建继续校验。
     */
    static void rejectLinkedPath(Path path) throws IOException {
        Path absolute = path.toAbsolutePath().normalize();
        Path current = absolute.getRoot();
        for (Path part : absolute) {
            current = current == null ? part : current.resolve(part);
            if (isLinkOrJunction(current)) {
                throw new IOException("拒绝写入经过符号链接/联接点的数据包路径: " + current);
            }
        }
    }

    /** 符号链接，以及 Windows 上 Java 不归类为 symbolic link 的目录联接点（junction）。 */
    private static boolean isLinkOrJunction(Path path) {
        if (Files.isSymbolicLink(path)) {
            return true;
        }
        try {
            // junction 在 NOFOLLOW 属性里表现为 other；普通文件/目录不受影响。
            return Files.readAttributes(path, BasicFileAttributes.class, LinkOption.NOFOLLOW_LINKS).isOther();
        } catch (IOException | UnsupportedOperationException ignored) {
            // 路径不存在或属性不可读：交给后续创建/写入失败处理，不在这里误报。
            return false;
        }
    }

    private static String sha256(byte[] content) {
        try {
            return HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256").digest(content));
        } catch (NoSuchAlgorithmException exception) {
            throw new IllegalStateException("JVM 缺少 SHA-256 实现", exception);
        }
    }
}
