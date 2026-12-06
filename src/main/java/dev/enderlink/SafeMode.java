package dev.enderlink;

import java.util.concurrent.atomic.AtomicReference;

public final class SafeMode {
    private static final AtomicReference<String> FAILURE = new AtomicReference<>();
    private static volatile boolean loginHookReady;
    private static volatile boolean pauseHookReady;

    private SafeMode() {}

    public static String failure() { return FAILURE.get(); }
    public static void disable(String reason) { FAILURE.compareAndSet(null, reason); }
    public static boolean loginHookReady() { return loginHookReady; }
    public static void markLoginHookReady() { loginHookReady = true; }
    public static boolean pauseHookReady() { return pauseHookReady; }
    public static void markPauseHookReady() { pauseHookReady = true; }
}
