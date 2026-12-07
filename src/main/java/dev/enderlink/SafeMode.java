package dev.enderlink;

import java.util.concurrent.atomic.AtomicReference;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;

public final class SafeMode {
    private static final AtomicReference<String> FAILURE = new AtomicReference<>();
    private static volatile boolean loginHookReady;
    private static volatile boolean pauseHookReady;
    private static final Set<String> WORLD_HOOKS = ConcurrentHashMap.newKeySet();

    private SafeMode() {}

    public static String failure() { return FAILURE.get(); }
    public static void disable(String reason) { FAILURE.compareAndSet(null, reason); }
    public static boolean loginHookReady() { return loginHookReady; }
    public static void markLoginHookReady() { loginHookReady = true; }
    public static boolean pauseHookReady() { return pauseHookReady; }
    public static void markPauseHookReady() { pauseHookReady = true; }
    public static void markWorldHookReady(String hook) { WORLD_HOOKS.add(hook); }
    public static boolean worldHooksReady() { return WORLD_HOOKS.size() == 8; }
}
