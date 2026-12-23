package io.github.tlm.folia.open;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;

import static java.nio.file.LinkOption.NOFOLLOW_LINKS;

/** 同版本也更新原装标记。带旧标记的自定义内容保留给兼容读取逻辑。 */
final class ChestLootConfig {
    static final String PATH = "configuration/chest_loot.yml";
    private static final String LEGACY = "xiaomengmaid:chest_loot_modifier:";
    private static final String CURRENT = "maidtales:chest_loot_modifier:";

    private ChestLootConfig() {}

    /** 返回 true 表示已处理旧配置，安装器不得再按版本覆盖。 */
    static boolean migrateLegacy(Path bundled, Path installed) throws IOException {
        if (Files.isSymbolicLink(installed.getParent()) || Files.isSymbolicLink(installed.getParent().getParent())) {
            return true;
        }
        if (Files.notExists(installed, NOFOLLOW_LINKS)) return false;
        if (!Files.isRegularFile(installed, NOFOLLOW_LINKS)) return true;
        String old;
        try {
            old = Files.readString(installed);
        } catch (java.nio.charset.MalformedInputException malformed) {
            return true;
        }
        if (!old.contains(LEGACY)) return false;
        String stock = Files.readString(bundled).replace(CURRENT, LEGACY);
        if (old.replace("\r\n", "\n").equals(stock.replace("\r\n", "\n"))) {
            PackSettings.write(installed, old.replace(LEGACY, CURRENT));
        }
        return true;
    }
}
