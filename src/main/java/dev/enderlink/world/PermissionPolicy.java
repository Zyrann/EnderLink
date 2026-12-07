package dev.enderlink.world;

import java.util.Locale;
import java.util.Set;

public final class PermissionPolicy {
    public enum Rule { NORMAL, VOTE, BLOCKED }

    private static final Set<String> NORMAL = Set.of("enderlink", "help", "list", "msg", "tell", "w", "me", "teammsg", "tm", "trigger");
    private static final Set<String> BLOCKED = Set.of("op", "deop", "execute", "function", "schedule", "return", "reload", "datapack",
            "publish", "stop", "debug", "jfr", "save-off", "save-on", "save-all", "transfer");

    private PermissionPolicy() {}

    public static int level(int vanilla, boolean managed, boolean granted) {
        return managed ? (granted ? 4 : 0) : vanilla;
    }

    public static Rule rule(String root) {
        root = root.toLowerCase(Locale.ROOT);
        String bare = root.substring(root.lastIndexOf(':') + 1);
        if (BLOCKED.contains(bare)) return Rule.BLOCKED;
        if ((root.equals(bare) || root.startsWith("minecraft:")) && NORMAL.contains(bare)) return Rule.NORMAL;
        return Rule.VOTE;
    }
}
