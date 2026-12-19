package io.github.tlm.folia.open;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.Paths;
import java.security.MessageDigest;
import java.util.Arrays;
import java.util.HexFormat;
import java.util.List;
import java.util.Map;
import java.util.TreeSet;
import java.util.stream.Stream;

/**
 * 执行真实 {@link MaidEnchantmentPack} 的释放逻辑（纯文件 IO，不启动服务器）。
 *
 * <p>用法：{@code <case> <dataDir> <sourceV1> [sourceV2]}；source 目录模拟 jar 内
 * {@code datapacks/maid_enchantments/} 的资源树。case 覆盖：首次释放 / 幂等 / 服主修改保留 /
 * 旧版本升级 / 无清单 / jar 缺文件 / 普通路径守卫 / 链接数据目录拒绝（data 或 datapacks 为链接）。</p>
 */
public final class EnchantmentPackIoRegression {

    private static int failures;

    private EnchantmentPackIoRegression() {
    }

    public static void main(String[] args) throws Exception {
        if (args.length < 3) {
            throw new IllegalArgumentException("usage: <case> <dataDir> <sourceV1> [sourceV2]");
        }
        String mode = args[0];
        Path data = Paths.get(args[1]);
        Path first = Paths.get(args[2]);
        Path second = args.length > 3 ? Paths.get(args[3]) : null;
        switch (mode) {
            case "fresh" -> fresh(data, first);
            case "same" -> same(data, first);
            case "user-edit" -> userEdit(data, first);
            case "upgrade" -> upgrade(data, first, required(second));
            case "no-manifest" -> noManifest(data, first, required(second));
            case "missing-bundle" -> missingBundle(data, first);
            case "guard-normal" -> guardNormal(data);
            case "linked-data" -> expectLinkedRejection(data, first);
            case "linked-datapacks" -> expectLinkedRejection(data, first);
            default -> throw new IllegalArgumentException("unknown case " + mode);
        }
        if (failures > 0) {
            throw new AssertionError(failures + " enchantment datapack assertions failed");
        }
        System.out.println("enchantment-pack OK: " + mode);
    }

    /** 首次释放：除按版本转换的 pack.mcmeta 外逐字节核对，清单记录哈希，不产生多余文件。 */
    private static void fresh(Path data, Path source) throws Exception {
        MaidEnchantmentPack.Release release = MaidEnchantmentPack.release(data, source(source));
        Path pack = MaidEnchantmentPack.packDirectory(data);
        TreeSet<String> expected = new TreeSet<>(MaidEnchantmentPack.bundledFiles());
        check(release.usable(), "fresh bundle usable");
        check(release.missing().isEmpty(), "fresh bundle has no missing resources");
        check(release.written() == expected.size(), "wrote every whitelisted file: " + release.written());
        check(release.updated() == 0, "fresh bundle updates nothing");
        check(release.unchanged() == 0, "fresh bundle has no unchanged file");
        check(release.preserved().isEmpty(), "fresh bundle preserves nothing");
        for (String relative : expected) {
            Path target = pack.resolve(relative);
            check(Files.isRegularFile(target), "released " + relative);
            if (relative.equals("pack.mcmeta")) continue;
            check(Arrays.equals(Files.readAllBytes(target), Files.readAllBytes(source.resolve(relative))),
                    "byte-identical " + relative);
        }
        check(fileCount(pack) == expected.size(), "no extra files released: " + fileCount(pack));
        check(manifestMatchesDisk(data, pack), "manifest records released hashes");
    }

    /** 重复释放幂等：第二次不写盘。 */
    private static void same(Path data, Path source) throws Exception {
        MaidEnchantmentPack.release(data, source(source));
        MaidEnchantmentPack.Release second = MaidEnchantmentPack.release(data, source(source));
        check(second.written() == 0, "repeat release writes nothing: " + second.written());
        check(second.updated() == 0, "repeat release updates nothing");
        check(second.unchanged() == MaidEnchantmentPack.bundledFiles().size(),
                "repeat release counts all files unchanged: " + second.unchanged());
        check(second.preserved().isEmpty(), "repeat release preserves nothing");
    }

    /** 服主修改过的文件保留并报告；被删的白名单文件恢复。 */
    private static void userEdit(Path data, Path source) throws Exception {
        MaidEnchantmentPack.release(data, source(source));
        Path pack = MaidEnchantmentPack.packDirectory(data);
        Path editedFile = pack.resolve("pack.mcmeta");
        byte[] operator = "{\"pack\":{\"description\":\"operator edit\",\"min_format\":101,\"max_format\":121}}\n"
                .getBytes(StandardCharsets.UTF_8);
        Files.write(editedFile, operator);
        Path deletedFile = pack.resolve("data/touhou_little_maid/enchantment/speedy.json");
        Files.delete(deletedFile);
        MaidEnchantmentPack.Release release = MaidEnchantmentPack.release(data, source(source));
        check(release.written() == 1, "deleted whitelist file restored: " + release.written());
        check(release.preserved().equals(List.of("pack.mcmeta")),
                "operator-edited file preserved and reported: " + release.preserved());
        check(Arrays.equals(Files.readAllBytes(editedFile), operator),
                "operator edit kept byte-for-byte");
        check(Files.isRegularFile(deletedFile), "deleted file restored");
        check(fileCount(pack) == MaidEnchantmentPack.bundledFiles().size(), "restore adds no extra files");
    }

    /** 旧版本释放且未修改：允许被新 jar 内容覆盖；之后再次释放幂等。 */
    private static void upgrade(Path data, Path oldSource, Path newSource) throws Exception {
        MaidEnchantmentPack.release(data, source(oldSource));
        MaidEnchantmentPack.Release upgraded = MaidEnchantmentPack.release(data, source(newSource));
        String changed = "data/touhou_little_maid/enchantment/impeding.json";
        check(upgraded.updated() == 1, "old unmodified release upgraded: " + upgraded.updated());
        check(upgraded.preserved().isEmpty(), "upgrade preserves nothing: " + upgraded.preserved());
        check(Arrays.equals(Files.readAllBytes(MaidEnchantmentPack.packDirectory(data).resolve(changed)),
                Files.readAllBytes(newSource.resolve(changed))), "upgraded file matches new bundle");
        MaidEnchantmentPack.Release again = MaidEnchantmentPack.release(data, source(newSource));
        check(again.unchanged() == MaidEnchantmentPack.bundledFiles().size(),
                "upgraded pack release is idempotent");
    }

    /** 没有释放清单时无法证明来源：与 jar 不同的文件按服主修改保留。 */
    private static void noManifest(Path data, Path oldSource, Path newSource) throws Exception {
        MaidEnchantmentPack.release(data, source(oldSource));
        Files.delete(MaidEnchantmentPack.manifestFile(data));
        MaidEnchantmentPack.Release release = MaidEnchantmentPack.release(data, source(newSource));
        String changed = "data/touhou_little_maid/enchantment/impeding.json";
        check(release.preserved().contains(changed),
                "without manifest a differing file is preserved: " + release.preserved());
        check(Arrays.equals(Files.readAllBytes(MaidEnchantmentPack.packDirectory(data).resolve(changed)),
                Files.readAllBytes(oldSource.resolve(changed))), "provenance-less file kept as-is");
    }

    /** jar 内缺少白名单文件：结果标记不可用，但已存在的其它文件照常释放。 */
    private static void missingBundle(Path data, Path source) throws Exception {
        MaidEnchantmentPack.Release release = MaidEnchantmentPack.release(data, source(source));
        String missing = "data/touhou_little_maid/enchantment/speedy.json";
        check(!release.usable(), "missing jar resource makes bundle unusable");
        check(release.missing().contains(missing), "missing resource reported: " + release.missing());
        check(Files.isRegularFile(MaidEnchantmentPack.packDirectory(data).resolve("pack.mcmeta")),
                "remaining whitelist files still released");
    }

    /** 普通目录（含尚不存在的子路径）不得被链接守卫误判。 */
    private static void guardNormal(Path data) throws Exception {
        MaidEnchantmentPack.rejectLinkedPath(data);
        MaidEnchantmentPack.rejectLinkedPath(data.resolve("not-created-yet").resolve("child.json"));
    }

    /** 数据目录或其 datapacks 目录是符号链接/联接点时，释放必须拒绝且不在链接目标里创建文件。 */
    private static void expectLinkedRejection(Path data, Path source) throws Exception {
        try {
            MaidEnchantmentPack.release(data, source(source));
        } catch (IOException expected) {
            check(!Files.exists(MaidEnchantmentPack.packDirectory(data)),
                    "linked path rejection must not create the pack directory");
            System.out.println("linked path rejected: " + expected.getMessage());
            return;
        }
        check(false, "release must reject linked data/datapacks path");
    }

    private static MaidEnchantmentPack.Source source(Path directory) {
        return relativePath -> {
            Path file = directory.resolve(relativePath);
            return Files.isRegularFile(file) ? Files.newInputStream(file) : null;
        };
    }

    private static Path required(Path path) {
        if (path == null) {
            throw new IllegalArgumentException("case requires a second source directory");
        }
        return path;
    }

    private static void check(boolean condition, String message) {
        if (!condition) {
            failures++;
            System.err.println("FAIL: " + message);
        }
    }

    private static int fileCount(Path root) throws IOException {
        try (Stream<Path> paths = Files.walk(root)) {
            return (int) paths.filter(Files::isRegularFile).count();
        }
    }

    private static boolean manifestMatchesDisk(Path data, Path pack) throws Exception {
        Map<String, String> entries = MaidEnchantmentPack.readManifest(MaidEnchantmentPack.manifestFile(data));
        if (entries.size() != MaidEnchantmentPack.bundledFiles().size()) {
            return false;
        }
        for (String relative : MaidEnchantmentPack.bundledFiles()) {
            String recorded = entries.get(relative);
            if (recorded == null || !recorded.equals(sha256(Files.readAllBytes(pack.resolve(relative))))) {
                return false;
            }
        }
        return true;
    }

    private static String sha256(byte[] content) throws Exception {
        return HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256").digest(content));
    }
}
