package dev.enderlink.steam;

import com.codedisaster.steamworks.SteamAPI;
import com.codedisaster.steamworks.SteamNativeHandle;
import com.codedisaster.steamworks.SteamUser;
import com.codedisaster.steamworks.SteamUserCallback;
import com.sun.jna.Pointer;
import dev.enderlink.transport.JoinCode;
import dev.enderlink.transport.PeerTransport;
import io.netty.channel.DefaultEventLoop;
import io.netty.channel.EventLoop;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import java.io.IOException;
import java.nio.ByteBuffer;
import java.security.SecureRandom;
import java.util.ArrayList;
import java.util.Iterator;
import java.util.List;
import java.util.concurrent.TimeUnit;
import java.util.function.Consumer;

public final class SteamService implements AutoCloseable {
    public record Friend(long id, String name, boolean online, boolean hosting) {}
    public record Invite(long from, String name) {}
    public record Status(boolean ready, boolean checking, String message) {}

    private static final Logger LOGGER = LoggerFactory.getLogger("EnderLink");
    private static final int HELLO = 0x454c4b01;
    private static final byte ACCEPTED = 1;
    private static final byte REJECTED = 2;
    private final EventLoop loop = new DefaultEventLoop(task -> {
        Thread thread = new Thread(task, "EnderLink Steam");
        thread.setDaemon(true);
        return thread;
    });
    private final SteamLibraries libraries = new SteamLibraries();
    private final Consumer<Invite> inviteReceiver;
    private final SecureRandom random = new SecureRandom();
    private final List<Admission> admissions = new ArrayList<>();
    private volatile Status status = new Status(false, true, "Connecting to Steam in the background…");
    private volatile List<Friend> friends = List.of();
    private volatile JoinCode code;
    private PeerTransport<Long> transport;
    private SteamSocial social;
    private SteamNative api;
    private Pointer userInterface;
    private long localPeer;
    private long nextSocialUpdate;
    private int startupChecks;
    private boolean initialized;
    private boolean initInProgress;

    public SteamService(Consumer<Invite> inviteReceiver) {
        this.inviteReceiver = inviteReceiver;
        loop.scheduleWithFixedDelay(this::poll, 0, 5, TimeUnit.MILLISECONDS);
    }

    public Status status() { return status; }
    public JoinCode code() { return code; }
    public List<Friend> friends() { return friends; }
    public EventLoop loop() { return loop; }

    public void start() {
        loop.execute(() -> {
            if (initInProgress || transport != null) return;
            initInProgress = true;
            startupChecks = 0;
            status = new Status(false, true, "Connecting to Steam in the background…");
            initialize(true);
        });
    }

    private void initialize(boolean launch) {
        if (!initInProgress) return;
        try {
            int appId = SteamAppId.configured();
            if (api == null) {
                SteamNative candidate = new SteamNative(libraries.open());
                candidate.verifySymbols();
                api = candidate;
            }
            if (!initialized) initialized = SteamBootstrap.initialize(appId);
            if (!initialized) {
                if (launch && !SteamBootstrap.running()) {
                    if (!SteamBootstrap.start()) {
                        unavailable("Install Steam and sign in, then return here and select Retry.");
                        return;
                    }
                    status = new Status(false, true, "Starting Steam in the background…");
                }
                retryInitialization("Steam couldn't connect. Open Steam, sign in online and select Retry. "
                        + "Your Steam account also needs access to the configured AppID.");
                return;
            }
            userInterface = api.accessor("SteamUser_v023");
            if (!api.truth("ISteamUser_BLoggedOn", userInterface)) {
                retryInitialization("Sign in to Steam in online mode and select Retry.");
                return;
            }
            if (api.number("ISteamUtils_GetAppID", api.accessor("SteamUtils_v010")) != appId) {
                unavailable("Steam is using a different AppID. Check your EnderLink configuration and restart Minecraft.");
                return;
            }
            var steamUser = new SteamUser(new SteamUserCallback() {});
            try {
                localPeer = SteamNativeHandle.getNativeHandle(steamUser.getSteamID());
            } finally {
                steamUser.dispose();
            }
            Pointer utils = api.accessor("SteamNetworkingUtils_SteamAPI_v004");
            api.call(SteamNative.UTILS + "InitRelayNetworkAccess", utils);
            social = new SteamSocial(api, utils);
            transport = new SteamTransport(api, utils);
            initInProgress = false;
            status = new Status(true, false, "Steam is ready in the background.");
            LOGGER.info("Steam initialized for AppID {}", Integer.toUnsignedString(appId));
        } catch (IOException | IllegalArgumentException error) {
            LOGGER.warn("Steam setup failed", error);
            unavailable(error.getMessage());
        } catch (Exception | LinkageError error) {
            LOGGER.warn("Steam setup failed", error);
            unavailable("Minecraft couldn't start EnderLink's Steam libraries. See latest.log for details.");
        }
    }

    private void retryInitialization(String message) {
        if (++startupChecks >= 30) unavailable(message);
        else loop.schedule(() -> initialize(false), 1, TimeUnit.SECONDS);
    }

    private void unavailable(String message) {
        initInProgress = false;
        status = new Status(false, false, message);
        LOGGER.info("Steam unavailable: {}", message);
        releaseSteam();
    }

    public void host(Consumer<PeerTransport.Stream<Long>> accept, Consumer<String> result) {
        loop.execute(() -> {
            if (transport == null) {
                result.accept(status.message());
                return;
            }
            if (code != null) {
                result.accept("Your world is already open to friends.");
                return;
            }
            long token;
            do token = random.nextLong(); while (token == 0);
            try {
                transport.listen(stream -> admissions.add(new Admission(stream, true, 0, accept, ignored -> {})));
                code = new JoinCode(localPeer, token);
                result.accept(social.publish(true) ? "Your world is open to friends."
                        : "Your world is open. Steam couldn't publish its status, so share the join code.");
            } catch (IOException error) {
                result.accept(error.getMessage());
            }
        });
    }

    public void stopHosting() {
        loop.execute(() -> {
            code = null;
            if (transport != null) transport.stopListening();
            if (social != null) social.publish(false);
        });
    }

    public Runnable join(long host, long token, Consumer<PeerTransport.Stream<Long>> connected, Consumer<String> failed) {
        var attempt = new JoinAttempt();
        loop.execute(() -> {
            if (attempt.cancelled) return;
            if (transport == null) failed.accept(status.message());
            else if (host == localPeer) failed.accept("This is your own world. Share the code with someone else.");
            else attempt.closeStream = transport.connect(host, stream -> {
                if (attempt.cancelled) {
                    stream.close();
                    return;
                }
                attempt.admission = new Admission(stream, false, token, connected, failed);
                admissions.add(attempt.admission);
            }, failed);
        });
        return attempt::cancel;
    }

    public void invite(long friend, Consumer<String> result) {
        loop.execute(() -> {
            if (code == null || social == null) {
                result.accept("Open your world to friends before sending an invite.");
                return;
            }
            try {
                social.send(friend);
                result.accept("Invite queued. Your friend can open it in Minecraft while EnderLink is running.");
            } catch (IOException error) {
                result.accept(error.getMessage());
            }
        });
    }

    private void poll() {
        if (transport == null) return;
        try {
            SteamAPI.runCallbacks();
            transport.poll();
            social.poll(inviteReceiver);
            long now = System.nanoTime();
            if (now - nextSocialUpdate >= 0) {
                if (!SteamAPI.isSteamRunning(true) || !api.truth("ISteamUser_BLoggedOn", userInterface)) {
                    unavailable("Steam disconnected. Sign in again and select Retry.");
                    return;
                }
                friends = social.list();
                nextSocialUpdate = now + TimeUnit.SECONDS.toNanos(1);
            }
            Iterator<Admission> iterator = admissions.iterator();
            while (iterator.hasNext()) {
                if (iterator.next().poll(now)) iterator.remove();
            }
        } catch (RuntimeException | LinkageError error) {
            LOGGER.warn("Steam connection loop failed", error);
            unavailable("EnderLink lost its connection to Steam. Select Retry to reconnect.");
        }
    }

    private void releaseSteam() {
        code = null;
        friends = List.of();
        for (Admission admission : admissions) {
            admission.stream.close();
            if (!admission.inbound) admission.failed.accept("Steam disconnected. Sign in and try joining again.");
        }
        admissions.clear();
        if (transport != null) {
            transport.close();
            transport = null;
        }
        if (social != null) {
            social.close();
            social = null;
        }
        if (initialized) {
            SteamAPI.shutdown();
            initialized = false;
        }
    }

    @Override
    public void close() {
        if (loop.isShuttingDown()) return;
        loop.submit(() -> {
            initInProgress = false;
            try {
                releaseSteam();
            } finally {
                loop.shutdownGracefully(0, 1, TimeUnit.SECONDS);
            }
        }).awaitUninterruptibly(1500);
    }

    private final class JoinAttempt {
        private volatile boolean cancelled;
        private Runnable closeStream;
        private Admission admission;

        private void cancel() {
            cancelled = true;
            if (loop.isShuttingDown()) return;
            loop.execute(() -> {
                if (admission != null) admissions.remove(admission);
                if (closeStream != null) closeStream.run();
            });
        }
    }

    private final class Admission {
        private final PeerTransport.Stream<Long> stream;
        private final boolean inbound;
        private final Consumer<PeerTransport.Stream<Long>> connected;
        private final Consumer<String> failed;
        private final long deadline = System.nanoTime() + TimeUnit.SECONDS.toNanos(8);
        private byte[] outgoing;

        private Admission(PeerTransport.Stream<Long> stream, boolean inbound, long token,
                          Consumer<PeerTransport.Stream<Long>> connected, Consumer<String> failed) {
            this.stream = stream;
            this.inbound = inbound;
            this.connected = connected;
            this.failed = failed;
            if (!inbound) outgoing = ByteBuffer.allocate(12).putInt(HELLO).putLong(token).array();
        }

        private boolean poll(long now) {
            try {
                if (now - deadline >= 0) throw new IOException("The host didn't answer in time.");
                if (inbound && outgoing == null) {
                    byte[] message = stream.receive();
                    if (message == null) return false;
                    outgoing = new byte[] {authorized(message) ? ACCEPTED : REJECTED};
                }
                if (outgoing != null) {
                    if (!stream.send(outgoing)) return false;
                    boolean accepted = outgoing[0] == ACCEPTED;
                    outgoing = null;
                    if (inbound) {
                        if (accepted) connected.accept(stream);
                        else stream.close();
                        return true;
                    }
                }
                byte[] reply = stream.receive();
                if (reply == null) return false;
                if (reply.length != 1 || reply[0] != ACCEPTED) {
                    throw new IOException("The host didn't accept this join. Ask for a fresh join code or check that you're Steam friends.");
                }
                connected.accept(stream);
            } catch (IOException error) {
                stream.close();
                failed.accept(error.getMessage());
            } catch (RuntimeException error) {
                stream.close();
                failed.accept("Minecraft couldn't open the Steam connection.");
                LOGGER.warn("Could not open a peer channel", error);
            }
            return true;
        }

        private boolean authorized(byte[] bytes) {
            JoinCode current = code;
            if (current == null || bytes.length != 12) return false;
            ByteBuffer hello = ByteBuffer.wrap(bytes);
            if (hello.getInt() != HELLO) return false;
            long token = hello.getLong();
            return token == 0 ? social.isFriend(stream.remotePeer()) : current.token() == token;
        }
    }
}
