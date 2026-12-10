package dev.enderlink.client;

import java.util.concurrent.TimeUnit;

final class ReconnectPolicy {
    static final int MAX_ATTEMPTS = 3;
    private final long expires;
    private long nextAttempt;
    private int attempts;

    ReconnectPolicy(long now) {
        expires = now + TimeUnit.SECONDS.toNanos(45);
        nextAttempt = now + TimeUnit.SECONDS.toNanos(1);
    }

    boolean expired(long now) { return now - expires >= 0; }
    boolean canRetry(long now) { return attempts < MAX_ATTEMPTS && !expired(now); }
    boolean ready(long now) { return canRetry(now) && now - nextAttempt >= 0; }
    int beginAttempt() { return ++attempts; }

    void retryAfter(long now) {
        nextAttempt = now + TimeUnit.SECONDS.toNanos(1L << attempts);
    }

    static boolean temporaryFailure(String reason) {
        return reason != null && (reason.startsWith("Steam didn't establish the connection in time.")
                || reason.startsWith("Steam closed the connection before Minecraft login.")
                || reason.startsWith("Steam couldn't start the connection.")
                || reason.startsWith("The Steam connection has closed.")
                || reason.startsWith("The connection ended during the compatibility check.")
                || reason.startsWith("Steam disconnected.")
                || reason.startsWith("The host didn't answer in time."));
    }
}
