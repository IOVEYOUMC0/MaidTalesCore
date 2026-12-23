package io.github.tlm.folia.open;

import org.bukkit.command.CommandSender;
import org.junit.jupiter.api.Test;

import java.lang.reflect.Proxy;
import java.util.List;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.assertEquals;

final class PermissionMigrationTest {
    private static final String CURRENT = OpenPlugin.ADMIN;
    private static final String LEGACY = OpenPlugin.LEGACY_ADMIN;

    private static void assertAccess(boolean op, Map<String, Boolean> explicit, boolean expected) {
        var sender = (CommandSender) Proxy.newProxyInstance(
                CommandSender.class.getClassLoader(),
                new Class<?>[]{CommandSender.class},
                (proxy, method, args) -> switch (method.getName()) {
                    case "isOp" -> op;
                    case "hasPermission" -> explicit.getOrDefault((String) args[0], op);
                    // Bukkit 将默认授予的节点也放入有效权限表。
                    case "isPermissionSet" -> op || explicit.containsKey(args[0]);
                    default -> throw new AssertionError(method);
                });
        String context = "op=" + op + ", permissions=" + explicit;
        assertEquals(expected, PackMenu.allowed(sender), context);
        assertEquals(expected, new TlmLibCommand(null, null, null).canUse(sender), context);
    }

    @Test
    void defaultPermissionUsesBukkitResult() {
        assertAccess(true, Map.of(), true);
        assertAccess(false, Map.of(), false);
    }

    @Test
    void eitherRenamedNodeCanAuthorize() {
        for (boolean op : List.of(false, true)) {
            assertAccess(op, Map.of(CURRENT, true), true);
            assertAccess(op, Map.of(LEGACY, true), true);
            assertAccess(op, Map.of(CURRENT, true, LEGACY, true), true);
        }
    }

    @Test
    void eitherExplicitDenialOverridesTheOtherGrant() {
        for (boolean op : List.of(false, true)) {
            assertAccess(op, Map.of(CURRENT, false), false);
            assertAccess(op, Map.of(LEGACY, false), false);
            assertAccess(op, Map.of(CURRENT, false, LEGACY, true), false);
            assertAccess(op, Map.of(CURRENT, true, LEGACY, false), false);
            assertAccess(op, Map.of(CURRENT, false, LEGACY, false), false);
        }
    }
}
