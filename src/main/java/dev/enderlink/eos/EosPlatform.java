package dev.enderlink.eos;

import com.sun.jna.Memory;
import com.sun.jna.Native;
import com.sun.jna.Platform;
import com.sun.jna.Pointer;
import io.netty.channel.DefaultEventLoop;
import io.netty.channel.EventLoop;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.ScheduledFuture;
import java.util.concurrent.TimeUnit;

/** Owns the EOS platform and its Device ID login on one event loop. */
public final class EosPlatform implements AutoCloseable {
    public record Status(boolean ready, boolean checking, String message) {}

    private static final int DEVICE_ID_CREDENTIAL = 10;
    private static final long DISABLE_OVERLAY = 2L;
    private static final long AUTH_TIMEOUT_SECONDS = 30;
    private final Path gameDir;
    private final EventLoop loop = new DefaultEventLoop(task -> {
        Thread thread = new Thread(task, "EnderLink Epic Online Services");
        thread.setDaemon(true);
        return thread;
    });
    private volatile Status status = new Status(false, false, "Epic Online Services has not started.");
    private volatile String localUserId;
    private volatile boolean closed;
    private CompletableFuture<String> startup;
    private EosNative api;
    private boolean ownsSdk;
    private Pointer platform;
    private Pointer connect;
    private Pointer p2p;
    private Pointer user;
    private ScheduledFuture<?> ticks;
    private ScheduledFuture<?> timeout;
    private Runnable beforeRelease;
    private long generation;
    private long authExpiryNotification;
    private boolean refreshing;
    // EOS can retain these Java callbacks until its platform is released.
    private EosNative.Notification deviceCreated;
    private EosNative.Notification loginCompleted;
    private EosNative.Notification userCreated;
    private EosNative.Notification authExpiring;

    public EosPlatform(Path gameDir) {
        this.gameDir = gameDir;
    }

    public Status status() { return status; }
    public String localUserId() { return localUserId; }
    public EventLoop loop() { return loop; }
    public EosNative nativeApi() { return api; }
    public Pointer p2pHandle() { return p2p; }
    public Pointer localUser() { return user; }

    /** Registers teardown for resources borrowing this platform's native handles on the EOS event loop. */
    public void beforeRelease(Runnable teardown) {
        if (!loop.inEventLoop() || platform == null || beforeRelease != null) {
            throw new IllegalStateException("Register EOS resource teardown once after sign-in on the EOS event loop.");
        }
        beforeRelease = teardown;
    }

    public synchronized CompletableFuture<String> start() {
        if (closed) return CompletableFuture.failedFuture(new IOException("Epic Online Services has closed."));
        if (startup != null && !startup.isCompletedExceptionally()) return startup;
        startup = new CompletableFuture<>();
        status = new Status(false, true, "Connecting to Epic Online Services…");
        CompletableFuture<String> attempt = startup;
        loop.execute(() -> begin(attempt));
        return attempt;
    }

    @Override
    public synchronized void close() {
        if (closed) return;
        closed = true;
        status = new Status(false, false, "Epic Online Services has closed.");
        if (startup != null) startup.completeExceptionally(new IOException(status.message()));
        loop.execute(() -> {
            try {
                releasePlatform();
            } finally {
                try {
                    if (ownsSdk) api.number("EOS_Shutdown");
                } finally {
                    loop.shutdownGracefully(0, 1, TimeUnit.SECONDS);
                }
            }
        });
    }

    private void begin(CompletableFuture<String> attempt) {
        if (closed) return;
        try {
            if (!Platform.isWindows() || Native.POINTER_SIZE != 8 || !Platform.isIntel()) {
                throw new IOException("Epic Online Services requires 64-bit Windows on an x64 processor.");
            }
            EosConfiguration config = EosConfiguration.load(gameDir);
            Path dll = gameDir.resolve(EosConfiguration.DLL_PATH);
            if (!Files.isRegularFile(dll)) {
                throw new IOException("Epic's Windows SDK library is missing. Place it at " + EosConfiguration.DLL_PATH + ".");
            }
            if (api == null) initialize(dll);
            createPlatform(config);
            long attemptGeneration = ++generation;
            ticks = loop.scheduleWithFixedDelay(() -> tick(attempt), 0, 10, TimeUnit.MILLISECONDS);
            timeout = loop.schedule(() -> fail(attempt, "Epic sign-in timed out. Check your internet connection and try again."),
                    AUTH_TIMEOUT_SECONDS, TimeUnit.SECONDS);
            createDevice(attemptGeneration, attempt);
        } catch (IOException ex) {
            fail(attempt, ex.getMessage());
        } catch (LinkageError | RuntimeException ex) {
            fail(attempt, "EnderLink could not start Epic Online Services. Check that the Windows x64 EOS SDK library is compatible.");
        }
    }

    private void initialize(Path dll) throws IOException {
        EosNative nativeApi = new EosNative(dll);
        try (Memory options = EosNative.options(72, 5);
             Memory name = EosNative.utf8("EnderLink");
             Memory version = EosNative.utf8("1.0")) {
            options.setPointer(32, name);
            options.setPointer(40, version);
            int result = nativeApi.number("EOS_Initialize", options);
            if (result != EosNative.SUCCESS && result != EosNative.ALREADY_CONFIGURED) {
                throw new IOException("Epic's SDK could not initialize (" + nativeApi.resultName(result) + ").");
            }
            ownsSdk = result == EosNative.SUCCESS;
            api = nativeApi;
        }
    }

    private void createPlatform(EosConfiguration config) throws IOException {
        // EOS_Platform_Options v15 is 144 bytes on Windows x64, with credentials by value.
        try (Memory options = EosNative.options(144, 15);
             Memory productId = EosNative.utf8(config.productId());
             Memory sandboxId = EosNative.utf8(config.sandboxId());
             Memory deploymentId = EosNative.utf8(config.deploymentId());
             Memory clientId = EosNative.utf8(config.clientId());
             Memory clientSecret = EosNative.utf8(config.clientSecret())) {
            options.setPointer(16, productId);
            options.setPointer(24, sandboxId);
            options.setPointer(32, clientId);
            options.setPointer(40, clientSecret);
            options.setPointer(80, deploymentId);
            options.setLong(88, DISABLE_OVERLAY);
            options.setInt(104, 4);
            platform = api.pointer("EOS_Platform_Create", options);
        }
        if (platform == null) throw new IOException("Epic could not open this deployment. Check " + EosConfiguration.CONFIG_PATH + ".");
        connect = api.pointer("EOS_Platform_GetConnectInterface", platform);
        p2p = api.pointer("EOS_Platform_GetP2PInterface", platform);
        if (connect == null || p2p == null) {
            throw new IOException("Epic could not provide sign-in and peer networking for this deployment.");
        }
    }

    private void tick(CompletableFuture<String> attempt) {
        try {
            api.call("EOS_Platform_Tick", platform);
        } catch (LinkageError | RuntimeException ex) {
            fail(attempt, "Epic Online Services stopped responding. Open EnderLink to try again.");
        }
    }

    private void createDevice(long expected, CompletableFuture<String> attempt) {
        deviceCreated = data -> {
            int result = data.getInt(0);
            afterCallback(expected, attempt, () -> {
                if (result == EosNative.SUCCESS || result == EosNative.DUPLICATE_NOT_ALLOWED) {
                    login(expected, attempt);
                } else {
                    fail(attempt, explain("create a device sign-in", result));
                }
            });
        };
        try (Memory options = EosNative.options(16, 1); Memory model = EosNative.utf8("Windows PC")) {
            options.setPointer(8, model);
            api.call("EOS_Connect_CreateDeviceId", connect, options, null, deviceCreated);
        }
    }

    private void login(long expected, CompletableFuture<String> attempt) {
        loginCompleted = data -> {
            int result = data.getInt(0);
            Pointer productUser = data.getPointer(16);
            Pointer continuance = data.getPointer(24);
            afterCallback(expected, attempt, () -> {
                if (result == EosNative.SUCCESS) ready(attempt, productUser);
                else if (result == EosNative.INVALID_USER && continuance != null && !refreshing) {
                    createUser(expected, attempt, continuance);
                } else fail(attempt, explain("sign in", result));
            });
        };
        try (Memory credentials = EosNative.options(24, 1);
             Memory loginInfo = EosNative.options(24, 2);
             Memory displayName = EosNative.utf8("EnderLink Player");
             Memory options = EosNative.options(24, 2)) {
            credentials.setInt(16, DEVICE_ID_CREDENTIAL);
            loginInfo.setPointer(8, displayName);
            options.setPointer(8, credentials);
            options.setPointer(16, loginInfo);
            api.call("EOS_Connect_Login", connect, options, null, loginCompleted);
        }
    }

    private void createUser(long expected, CompletableFuture<String> attempt, Pointer continuance) {
        userCreated = data -> {
            int result = data.getInt(0);
            Pointer productUser = data.getPointer(16);
            afterCallback(expected, attempt, () -> {
                if (result == EosNative.SUCCESS) ready(attempt, productUser);
                else fail(attempt, explain("register the device", result));
            });
        };
        try (Memory options = EosNative.options(16, 1)) {
            options.setPointer(8, continuance);
            api.call("EOS_Connect_CreateUser", connect, options, null, userCreated);
        }
    }

    private void ready(CompletableFuture<String> attempt, Pointer productUser) {
        String id = api.productUser(productUser);
        if (id == null || (refreshing && !id.equals(localUserId))) {
            fail(attempt, "Epic sign-in returned an unexpected player identity. Try signing in again.");
            return;
        }
        if (authExpiryNotification == 0) installRefresh(generation, attempt);
        cancelTimeout();
        refreshing = false;
        user = productUser;
        localUserId = id;
        status = new Status(true, false, "Epic Online Services is ready.");
        attempt.complete(id);
    }

    private void installRefresh(long expected, CompletableFuture<String> attempt) {
        authExpiring = data -> {
            Pointer expired = data.getPointer(8);
            afterCallback(expected, attempt, () -> {
                if (refreshing || !user.equals(expired)) return;
                refreshing = true;
                timeout = loop.schedule(() -> fail(attempt, "Epic sign-in renewal timed out. Try connecting again."),
                        AUTH_TIMEOUT_SECONDS, TimeUnit.SECONDS);
                login(expected, attempt);
            });
        };
        try (Memory options = EosNative.options(4, 1)) {
            authExpiryNotification = api.longValue("EOS_Connect_AddNotifyAuthExpiration", connect, options, null, authExpiring);
        }
        if (authExpiryNotification == 0) {
            throw new IllegalStateException("Epic SDK could not register for login renewal.");
        }
    }

    private void afterCallback(long expected, CompletableFuture<String> attempt, Runnable action) {
        loop.execute(() -> {
            if (closed || expected != generation) return;
            try {
                action.run();
            } catch (LinkageError | RuntimeException ex) {
                fail(attempt, "Epic Online Services could not finish signing in. Try connecting again.");
            }
        });
    }

    private String explain(String action, int result) {
        return switch (result) {
            case 1 -> "Epic Online Services could not connect. Check your internet connection.";
            case 4, 5 -> "Epic could not " + action + ". Check the deployment's credentials and Device ID permissions.";
            case 8 -> "Epic is receiving too many sign-in requests. Wait a moment and try again.";
            default -> "Epic could not " + action + " (" + api.resultName(result) + ").";
        };
    }

    private void fail(CompletableFuture<String> attempt, String message) {
        try {
            releasePlatform();
        } finally {
            synchronized (this) {
                if (!closed) status = new Status(false, false, message);
                if (startup == attempt && attempt.isDone()) startup = null;
                attempt.completeExceptionally(new IOException(message));
            }
        }
    }

    private void cancelTimeout() {
        if (timeout != null) timeout.cancel(false);
        timeout = null;
    }

    private void releasePlatform() {
        generation++;
        cancelTimeout();
        if (ticks != null) ticks.cancel(false);
        ticks = null;
        try {
            if (beforeRelease != null) beforeRelease.run();
        } finally {
            beforeRelease = null;
            try {
                if (platform != null) {
                    try {
                        if (authExpiryNotification != 0) {
                            api.call("EOS_Connect_RemoveNotifyAuthExpiration", connect, authExpiryNotification);
                        }
                    } finally {
                        api.call("EOS_Platform_Release", platform);
                    }
                }
            } finally {
                platform = connect = p2p = user = null;
                localUserId = null;
                authExpiryNotification = 0;
                refreshing = false;
                deviceCreated = loginCompleted = userCreated = authExpiring = null;
            }
        }
    }
}
