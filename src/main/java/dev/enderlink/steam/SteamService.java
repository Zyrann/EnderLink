package dev.enderlink.steam;

import com.codedisaster.steamworks.SteamAPI;
import com.codedisaster.steamworks.SteamNativeHandle;
import com.codedisaster.steamworks.SteamUser;
import com.codedisaster.steamworks.SteamUserCallback;
import com.sun.jna.Pointer;
import dev.enderlink.transport.PeerTransport;
import dev.enderlink.world.JoinProtection;
import io.netty.channel.DefaultEventLoop;
import io.netty.channel.EventLoop;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import java.io.IOException;
import java.nio.ByteBuffer;
import java.nio.charset.CharacterCodingException;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Iterator;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.concurrent.ArrayBlockingQueue;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.Future;
import java.util.concurrent.RejectedExecutionException;
import java.util.concurrent.ThreadPoolExecutor;
import java.util.concurrent.TimeUnit;
import java.util.function.Consumer;
import java.util.function.BiConsumer;
import java.util.function.Function;

public final class SteamService implements AutoCloseable {
    public record Friend(long id, String name, boolean online, boolean hosting, boolean membersWorld, String epicRoute) {
        public Friend(long id, String name, boolean online, boolean hosting) {
            this(id, name, online, hosting, false);
        }
        public Friend(long id, String name, boolean online, boolean hosting, boolean membersWorld) {
            this(id, name, online, hosting, membersWorld, "");
        }
    }
    public enum NoticeKind { INVITE, REQUEST, DECLINED, UNAVAILABLE }
    public record Notice(long from, String name, NoticeKind kind) {}
    public record Status(boolean ready, boolean checking, String message) {}
    public record Avatar(int width, int height, byte[] rgba) {}

    private static final Logger LOGGER = LoggerFactory.getLogger("EnderLink");
    private static final int HELLO = 0x454c4b01;
    private static final int PASSWORD_HELLO = 0x454c4b02;
    private static final int HELLO_BYTES = Integer.BYTES + Long.BYTES;
    private static final int MAX_PASSWORD_BYTES = JoinProtection.MAX_PASSWORD_LENGTH * 3;
    private static final byte ACCEPTED = 1;
    private static final byte REJECTED = 2;
    private static final byte BAD_REQUEST = 3;
    private static final byte FRIEND_REQUIRED = 4;
    private static final byte INVITE_REQUIRED = 5;
    private static final byte WHITELIST_REQUIRED = 6;
    private static final byte PASSWORD_REQUIRED = 7;
    private static final byte WRONG_PASSWORD = 8;
    private static final byte PASSWORD_BUSY = 9;
    private static final byte HOST_CLOSED = 10;
    private static final byte MEMBERSHIP_REQUIRED = 11;
    private static final int MAX_INVITES = 128;
    private static final long INVITE_LIFETIME = TimeUnit.MINUTES.toNanos(5);
    private static final long REJECTION_GRACE = TimeUnit.SECONDS.toNanos(2);
    private final EventLoop loop = new DefaultEventLoop(task -> {
        Thread thread = new Thread(task, "EnderLink Steam");
        thread.setDaemon(true);
        return thread;
    });
    private final ThreadPoolExecutor passwordChecks = new ThreadPoolExecutor(0, 1, 5, TimeUnit.SECONDS,
            new ArrayBlockingQueue<>(4), task -> {
                Thread thread = new Thread(task, "EnderLink password check");
                thread.setDaemon(true);
                return thread;
            });
    private final SteamLibraries libraries = new SteamLibraries();
    private final Consumer<Notice> noticeReceiver;
    private final Consumer<DirectMessage> chatReceiver;
    private final Consumer<GroupPacket> groupReceiver;
    private volatile Consumer<PartySignal> partyReceiver = ignored -> {};
    private final BiConsumer<Long, NoticeKind> worldActionReceiver;
    private final List<Admission> admissions = new ArrayList<>();
    private final LinkedHashMap<Long, Long> inviteGrants = new LinkedHashMap<>();
    private final LinkedHashMap<Long, Long> reconnectGrants = new LinkedHashMap<>();
    private final LinkedHashMap<Long, Long> incomingRequests = new LinkedHashMap<>();
    private final HashSet<Long> pendingMemberInvites = new HashSet<>();
    private final ConcurrentHashMap<Long, Long> outgoingRequests = new ConcurrentHashMap<>();
    private volatile Status status = new Status(false, true, "Connecting to Steam in the background…");
    private volatile List<Friend> friends = List.of();
    private volatile Map<Long, PeerTransport.Metrics> metrics = Map.of();
    private volatile boolean hosting;
    private volatile JoinProtection protection = JoinProtection.defaults();
    private PeerTransport<Long> transport;
    private SteamTransport transfers;
    private SteamSocial social;
    private SteamNative api;
    private Pointer userInterface;
    private volatile long localPeer;
    private volatile String localName = "";
    private volatile boolean localOnline;
    private SteamBootstrap.StartedSteam startedSteam;
    private long nextSocialUpdate;
    private int startupChecks;
    private boolean initialized;
    private boolean initInProgress;

    public SteamService(Consumer<Notice> noticeReceiver, Consumer<DirectMessage> chatReceiver,
                        Consumer<GroupPacket> groupReceiver, BiConsumer<Long, NoticeKind> worldActionReceiver) {
        this.noticeReceiver = noticeReceiver;
        this.chatReceiver = chatReceiver;
        this.groupReceiver = groupReceiver;
        this.worldActionReceiver = worldActionReceiver;
        loop.scheduleWithFixedDelay(this::poll, 0, 5, TimeUnit.MILLISECONDS);
    }

    public Status status() { return status; }
    public boolean hosting() { return hosting; }
    public List<Friend> friends() { return friends; }
    public Map<Long, PeerTransport.Metrics> connectionMetrics() { return metrics; }
    public EventLoop loop() { return loop; }
    public long localPeer() { return localPeer; }
    public String localName() { return localName; }
    public boolean localOnline() { return localOnline; }

    /** A Steam relay measurement, or null while Steam is still measuring. */
    public CompletableFuture<String> localPingLocation() {
        return relayMeasurement(SteamTransport::localPingLocation, null);
    }

    /** Estimated Steam-relay round trip in milliseconds, or -1 if no estimate is available. */
    public CompletableFuture<Integer> estimatePing(String first, String second) {
        return relayMeasurement(steam -> steam.estimatePing(first, second), -1);
    }

    private <T> CompletableFuture<T> relayMeasurement(Function<SteamTransport, T> sample, T unavailable) {
        var result = new CompletableFuture<T>();
        try {
            loop.execute(() -> {
                try {
                    result.complete(transport instanceof SteamTransport steam ? sample.apply(steam) : unavailable);
                } catch (RuntimeException | LinkageError error) {
                    LOGGER.debug("Steam relay measurements are unavailable.", error);
                    result.complete(unavailable);
                }
            });
        } catch (RejectedExecutionException stopped) {
            result.complete(unavailable);
        }
        return result;
    }

    public CompletableFuture<Avatar> avatar(long peer) {
        var result = new CompletableFuture<Avatar>();
        try {
            loop.execute(() -> {
                Avatar image = null;
                try {
                    if (social != null && peer != 0 && (peer == localPeer || social.isFriend(peer))) {
                        image = social.avatar(peer);
                    }
                } catch (Exception | LinkageError error) {
                    LOGGER.debug("Couldn't load a Steam avatar", error);
                } finally {
                    result.complete(image);
                }
            });
        } catch (RejectedExecutionException ignored) {
            result.complete(null);
        }
        return result;
    }

    public boolean requestPending(long peer) { return hasTime(outgoingRequests.get(peer), System.nanoTime()); }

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
                    startedSteam = SteamBootstrap.start();
                    if (startedSteam == null) {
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
            localName = social.personaName();
            localOnline = social.localOnline();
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
        host(JoinProtection.defaults(), accept, result);
    }

    public void host(JoinProtection settings, Consumer<PeerTransport.Stream<Long>> accept, Consumer<String> result) {
        loop.execute(() -> {
            if (transport == null) {
                result.accept(status.message());
                return;
            }
            if (hosting) {
                result.accept("Your world is already shared.");
                return;
            }
            try {
                transport.listen(stream -> admissions.add(new Admission(stream, true, null, accept, ignored -> {}, ignored -> {})));
                protection = settings;
                inviteGrants.clear();
                reconnectGrants.clear();
                incomingRequests.clear();
                pendingMemberInvites.clear();
                if (settings.membersOnly()) pendingMemberInvites.addAll(settings.whitelist());
                hosting = true;
                result.accept(social.publish(settings.acceptsRequests(), settings.membersOnly()) ? "Your world is shared."
                        : "Your world is shared, but Steam couldn't publish its status.");
            } catch (IOException error) {
                result.accept(error.getMessage());
            }
        });
    }

    public void stopHosting() {
        loop.execute(() -> {
            hosting = false;
            pendingMemberInvites.clear();
            inviteGrants.clear();
            reconnectGrants.clear();
            incomingRequests.clear();
            admissions.removeIf(admission -> {
                if (!admission.inbound) return false;
                admission.close();
                return true;
            });
            if (transport != null) transport.stopListening();
            if (social != null) {
                social.publish(false);
                social.publishEpicRoute("");
            }
        });
    }

    public void publishEpicRoute(String epicId) {
        if (!loop.isShuttingDown()) loop.execute(() -> {
            if (social != null) social.publishEpicRoute(epicId);
        });
    }

    public Runnable join(long host, String password, Consumer<PeerTransport.Stream<Long>> connected,
                         Consumer<String> failed, Consumer<String> passwordNeeded) {
        var attempt = new JoinAttempt();
        loop.execute(() -> {
            if (attempt.cancelled) return;
            if (transport == null) failed.accept(status.message());
            else if (host == localPeer) failed.accept("This is your own world.");
            else if (password.length() > JoinProtection.MAX_PASSWORD_LENGTH) failed.accept("The password is too long.");
            else {
                attempt.hello = new Hello(0, password).encode();
                attempt.closeStream = transport.connect(host, stream -> {
                    if (attempt.cancelled) {
                        attempt.clearHello();
                        stream.close();
                        return;
                    }
                    attempt.admission = new Admission(stream, false, attempt.hello, connected, failed, passwordNeeded);
                    attempt.hello = null;
                    admissions.add(attempt.admission);
                }, reason -> {
                    attempt.clearHello();
                    if (!attempt.cancelled) failed.accept(reason);
                });
            }
        });
        return attempt::cancel;
    }

    public void invite(long friend, Consumer<String> result) {
        loop.execute(() -> sendInvite(friend, result));
    }

    public void allowReconnect(long peer) {
        if (peer == 0 || loop.isShuttingDown()) return;
        loop.execute(() -> {
            if (!hosting || social == null || !protection.eligible(peer, social.isFriend(peer))) return;
            long now = System.nanoTime();
            reconnectGrants.values().removeIf(expiry -> !hasTime(expiry, now));
            if (reconnectGrants.size() >= MAX_INVITES) reconnectGrants.pollFirstEntry();
            reconnectGrants.put(peer, now + TimeUnit.SECONDS.toNanos(45));
        });
    }

    public void sendChat(DirectMessage message, Runnable sent, Consumer<String> failed) {
        sendChat(message.peer(), social -> social.send(message), sent, failed);
    }

    public void sendGroup(GroupPacket packet, Runnable sent, Consumer<String> failed) {
        sendChat(packet.peer(), social -> social.send(packet), sent, failed);
    }

    public void receivePartySignals(Consumer<PartySignal> receiver) { partyReceiver = receiver; }

    public void listenForTransfer(long expectedPeer, Consumer<PeerTransport.Stream<Long>> connected,
                                  Runnable listening, Consumer<String> failed) {
        loop.execute(() -> {
            try {
                transferTransport().listen(stream -> {
                    if (stream.remotePeer() == expectedPeer) connected.accept(stream);
                    else stream.close();
                });
                listening.run();
            } catch (IOException | RuntimeException | LinkageError error) {
                failed.accept("Steam couldn't open the handoff connection.");
            }
        });
    }

    public void connectTransfer(long peer, Consumer<PeerTransport.Stream<Long>> connected, Consumer<String> failed) {
        loop.execute(() -> {
            try {
                transferTransport().connect(peer, connected, failed);
            } catch (RuntimeException | LinkageError error) {
                failed.accept("Steam couldn't connect to the receiving player.");
            }
        });
    }

    public void stopTransferListener() {
        if (!loop.isShuttingDown()) loop.execute(() -> { if (transfers != null) transfers.stopListening(); });
    }

    private SteamTransport transferTransport() {
        if (transport == null) throw new IllegalStateException("Steam isn't ready.");
        if (transfers == null) {
            transfers = new SteamTransport(api, api.accessor("SteamNetworkingUtils_SteamAPI_v004"), 734);
        }
        return transfers;
    }

    public void sendPartySignal(PartySignal signal, Consumer<String> failed) {
        try {
            loop.execute(() -> {
                try {
                    if (social == null) failed.accept(status.message());
                    else social.send(signal);
                } catch (IOException | RuntimeException | LinkageError error) {
                    LOGGER.debug("Steam couldn't send an EnderLink session message", error);
                    failed.accept("Steam couldn't send the session message. Check that your friend is online.");
                }
            });
        } catch (RejectedExecutionException closed) {
            failed.accept("Steam is closed.");
        }
    }

    @FunctionalInterface
    private interface ChatSend {
        void send(SteamSocial social) throws IOException;
    }

    private void sendChat(long peer, ChatSend message, Runnable sent, Consumer<String> failed) {
        try {
            loop.execute(() -> {
                if (social == null) {
                    failed.accept(status.message());
                    return;
                }
                if (friends.stream().noneMatch(friend -> friend.id() == peer && friend.online())) {
                    failed.accept("Your Steam friend is offline.");
                    return;
                }
                try {
                    message.send(social);
                    sent.run();
                } catch (IOException error) {
                    failed.accept(error.getMessage());
                } catch (RuntimeException | LinkageError error) {
                    LOGGER.warn("Could not send a Steam private message", error);
                    failed.accept("Steam couldn't send your message. Try again.");
                }
            });
        } catch (RejectedExecutionException closed) {
            failed.accept("EnderLink's Steam connection is closed.");
        }
    }

    private void sendInvite(long friend, Consumer<String> result) {
        if (!hosting || social == null) {
            result.accept("Share your world before sending an invite.");
            return;
        }
        if (!protection.eligible(friend, social.isFriend(friend))) {
            result.accept("This player must be a Steam friend and meet your world's access settings.");
            return;
        }
        try {
            social.send(friend, NoticeKind.INVITE);
            remember(inviteGrants, friend, System.nanoTime());
            incomingRequests.remove(friend);
            worldActionReceiver.accept(friend, NoticeKind.INVITE);
            result.accept("Invite sent. Your friend can accept it in Minecraft.");
        } catch (IOException error) {
            result.accept(error.getMessage());
        }
    }

    public void requestJoin(long host, Consumer<String> result) {
        loop.execute(() -> {
            if (social == null) {
                result.accept(status.message());
                return;
            }
            long now = System.nanoTime();
            outgoingRequests.values().removeIf(expiration -> !hasTime(expiration, now));
            if (requestPending(host)) {
                result.accept("Your request is waiting for the host.");
                return;
            }
            if (outgoingRequests.size() >= MAX_INVITES) {
                result.accept("Wait for a reply before sending more requests.");
                return;
            }
            try {
                social.send(host, NoticeKind.REQUEST);
                outgoingRequests.put(host, now + INVITE_LIFETIME);
                worldActionReceiver.accept(host, NoticeKind.REQUEST);
                result.accept("Request sent. The host will decide whether to invite you.");
            } catch (IOException error) {
                result.accept(error.getMessage());
            }
        });
    }

    public void respond(long guest, boolean approve, Consumer<String> result) {
        loop.execute(() -> {
            if (social == null || !hosting || !hasTime(incomingRequests.get(guest), System.nanoTime())) {
                result.accept("That join request has expired.");
                return;
            }
            if (approve) {
                sendInvite(guest, result);
            } else {
                incomingRequests.remove(guest);
                reply(guest, NoticeKind.DECLINED);
                result.accept("Join request declined.");
            }
        });
    }

    private void receive(Notice notice) {
        long now = System.nanoTime();
        switch (notice.kind()) {
            case REQUEST -> {
                if (!hosting || !protection.acceptsRequests() || !protection.eligible(notice.from(), true)) {
                    reply(notice.from(), NoticeKind.UNAVAILABLE);
                } else if (!hasTime(incomingRequests.get(notice.from()), now)) {
                    remember(incomingRequests, notice.from(), now);
                    noticeReceiver.accept(notice);
                }
            }
            case INVITE -> {
                outgoingRequests.remove(notice.from());
                noticeReceiver.accept(notice);
            }
            case DECLINED, UNAVAILABLE -> {
                if (hasTime(outgoingRequests.remove(notice.from()), now)) noticeReceiver.accept(notice);
            }
        }
    }

    private void reply(long peer, NoticeKind kind) {
        try {
            social.send(peer, kind);
        } catch (IOException error) {
            LOGGER.debug("Could not deliver an EnderLink request reply.", error);
        }
    }

    private static boolean hasTime(Long expiration, long now) {
        return expiration != null && now - expiration < 0;
    }

    private static void remember(LinkedHashMap<Long, Long> entries, long peer, long now) {
        entries.values().removeIf(expiration -> !hasTime(expiration, now));
        entries.remove(peer);
        if (entries.size() >= MAX_INVITES) entries.pollFirstEntry();
        entries.put(peer, now + INVITE_LIFETIME);
    }

    private void poll() {
        if (transport == null) return;
        try {
            SteamAPI.runCallbacks();
            transport.poll();
            if (transfers != null) transfers.poll();
            social.poll(this::receive);
            social.pollChat(chatReceiver, groupReceiver);
            social.pollParty(partyReceiver);
            long now = System.nanoTime();
            if (now - nextSocialUpdate >= 0) {
                if (!SteamAPI.isSteamRunning(true) || !api.truth("ISteamUser_BLoggedOn", userInterface)) {
                    unavailable("Steam disconnected. Sign in again and select Retry.");
                    return;
                }
                friends = social.list();
                metrics = transport.connectionMetrics();
                if (!pendingMemberInvites.isEmpty()) {
                    for (Friend friend : friends) {
                        if (friend.online() && pendingMemberInvites.remove(friend.id())) {
                            sendInvite(friend.id(), message -> LOGGER.info("EnderLink member invitation: {}", message));
                        }
                    }
                }
                localName = social.personaName();
                localOnline = social.localOnline();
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
        hosting = false;
        pendingMemberInvites.clear();
        localPeer = 0;
        localName = "";
        localOnline = false;
        inviteGrants.clear();
        reconnectGrants.clear();
        incomingRequests.clear();
        outgoingRequests.clear();
        friends = List.of();
        metrics = Map.of();
        for (Admission admission : admissions) {
            admission.close();
            if (!admission.inbound) admission.failed.accept("Steam disconnected. Sign in and try joining again.");
        }
        admissions.clear();
        if (transfers != null) {
            transfers.close();
            transfers = null;
        }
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
                try {
                    if (startedSteam != null) startedSteam.shutdown();
                } catch (IOException error) {
                    LOGGER.warn("Couldn't close the Steam client EnderLink started", error);
                } finally {
                    startedSteam = null;
                    passwordChecks.shutdownNow();
                    loop.shutdownGracefully(0, 1, TimeUnit.SECONDS);
                }
            }
        }).awaitUninterruptibly(1500);
    }

    private final class JoinAttempt {
        private volatile boolean cancelled;
        private Runnable closeStream;
        private Admission admission;
        private byte[] hello;

        private void clearHello() {
            if (hello != null) {
                Arrays.fill(hello, (byte) 0);
                hello = null;
            }
        }

        private void cancel() {
            cancelled = true;
            if (loop.isShuttingDown()) return;
            loop.execute(() -> {
                clearHello();
                if (admission != null && admissions.remove(admission)) admission.close();
                if (closeStream != null) closeStream.run();
            });
        }
    }

    private final class Admission {
        private final PeerTransport.Stream<Long> stream;
        private final boolean inbound;
        private final Consumer<PeerTransport.Stream<Long>> connected;
        private final Consumer<String> failed;
        private final Consumer<String> passwordNeeded;
        private final long deadline = System.nanoTime() + TimeUnit.SECONDS.toNanos(8);
        private byte[] outgoing;
        private Future<Boolean> passwordCheck;
        private long rejectedAt;
        private boolean rejected;

        private Admission(PeerTransport.Stream<Long> stream, boolean inbound, byte[] outgoing,
                          Consumer<PeerTransport.Stream<Long>> connected, Consumer<String> failed,
                          Consumer<String> passwordNeeded) {
            this.stream = stream;
            this.inbound = inbound;
            this.connected = connected;
            this.failed = failed;
            this.passwordNeeded = passwordNeeded;
            this.outgoing = outgoing;
        }

        private boolean poll(long now) {
            try {
                if (rejected) {
                    // Leave the reliable rejection queued while the guest reads and closes its stream.
                    if (now - rejectedAt < REJECTION_GRACE) {
                        stream.receive();
                        return false;
                    }
                    close();
                    return true;
                }
                if (now - deadline >= 0) throw new IOException("The host didn't answer in time.");
                if (inbound && outgoing == null && !prepareReply(now)) return false;
                if (outgoing != null) {
                    if (!stream.send(outgoing)) return false;
                    boolean accepted = outgoing[0] == ACCEPTED;
                    Arrays.fill(outgoing, (byte) 0);
                    outgoing = null;
                    if (inbound) {
                        if (accepted) {
                            connected.accept(stream);
                            return true;
                        }
                        rejectedAt = now;
                        rejected = true;
                        return false;
                    }
                }
                byte[] reply = stream.receive();
                if (reply == null) return false;
                if (reply.length == 1 && (reply[0] == PASSWORD_REQUIRED || reply[0] == WRONG_PASSWORD)) {
                    close();
                    passwordNeeded.accept(rejectionMessage(reply));
                    return true;
                }
                if (reply.length != 1 || reply[0] != ACCEPTED) throw new IOException(rejectionMessage(reply));
                connected.accept(stream);
            } catch (IOException error) {
                close();
                failed.accept(error.getMessage());
            } catch (RuntimeException error) {
                close();
                failed.accept("Minecraft couldn't open the Steam connection.");
                LOGGER.warn("Could not open a peer channel", error);
            }
            return true;
        }

        private boolean prepareReply(long now) throws IOException {
            if (passwordCheck != null) {
                if (!passwordCheck.isDone()) return false;
                outgoing = new byte[] {passwordCheck.resultNow() ? ACCEPTED : WRONG_PASSWORD};
                passwordCheck = null;
                return true;
            }
            byte[] message = stream.receive();
            if (message == null) return false;
            Hello hello = Hello.decode(message);
            Arrays.fill(message, (byte) 0);
            byte reply = authorize(hello, now);
            if (reply == ACCEPTED && protection.hasPassword()) {
                if (hello.password().isEmpty()) reply = PASSWORD_REQUIRED;
                else {
                    JoinProtection currentProtection = protection;
                    try {
                        passwordCheck = passwordChecks.submit(() -> currentProtection.matchesPassword(hello.password()));
                        return false;
                    } catch (RejectedExecutionException busy) {
                        reply = PASSWORD_BUSY;
                    }
                }
            }
            outgoing = new byte[] {reply};
            return true;
        }

        private byte authorize(Hello hello, long now) {
            if (!hosting) return HOST_CLOSED;
            if (hello == null) return BAD_REQUEST;
            long peer = stream.remotePeer();
            boolean friend = social.isFriend(peer);
            boolean invited = hasTime(inviteGrants.get(peer), now) || hasTime(reconnectGrants.get(peer), now);
            if (protection.permits(peer, friend, invited)) return ACCEPTED;
            if (!friend) return FRIEND_REQUIRED;
            if (protection.membersOnly()) return MEMBERSHIP_REQUIRED;
            return protection.eligible(peer, true) ? INVITE_REQUIRED : WHITELIST_REQUIRED;
        }

        private void close() {
            if (passwordCheck != null) {
                passwordCheck.cancel(false);
                passwordChecks.purge();
            }
            if (outgoing != null) Arrays.fill(outgoing, (byte) 0);
            stream.close();
        }
    }

    private static String rejectionMessage(byte[] reply) {
        if (reply.length != 1) return "The host sent an invalid EnderLink join reply.";
        return switch (reply[0]) {
            case REJECTED -> "The host didn't accept this join. Ask for a new EnderLink invite.";
            case BAD_REQUEST -> "The host couldn't read this join request. Check that you both have a compatible EnderLink version.";
            case FRIEND_REQUIRED -> "This world can only be joined by the host's Steam friends.";
            case INVITE_REQUIRED -> "Ask the host for an invite or have them approve your join request.";
            case WHITELIST_REQUIRED -> "Your Steam account isn't on this world's whitelist.";
            case PASSWORD_REQUIRED -> "The host requires a password to join this world.";
            case WRONG_PASSWORD -> "That world password is incorrect.";
            case PASSWORD_BUSY -> "The host is checking several passwords. Try joining again shortly.";
            case HOST_CLOSED -> "The host has stopped sharing this world.";
            case MEMBERSHIP_REQUIRED -> "Ask the host to add your Steam account to this world's Members list.";
            default -> "The host sent an unknown EnderLink join reply.";
        };
    }

    record Hello(long token, String password) {
        @Override public String toString() { return "EnderLink admission request"; }

        byte[] encode() {
            if (password.length() > JoinProtection.MAX_PASSWORD_LENGTH) throw new IllegalArgumentException("The password is too long.");
            byte[] bytes = password.getBytes(StandardCharsets.UTF_8);
            try {
                return ByteBuffer.allocate(HELLO_BYTES + bytes.length)
                        .putInt(bytes.length == 0 ? HELLO : PASSWORD_HELLO).putLong(token).put(bytes).array();
            } finally {
                Arrays.fill(bytes, (byte) 0);
            }
        }

        static Hello decode(byte[] bytes) {
            if (bytes.length < HELLO_BYTES || bytes.length > HELLO_BYTES + MAX_PASSWORD_BYTES) return null;
            ByteBuffer buffer = ByteBuffer.wrap(bytes);
            int version = buffer.getInt();
            long token = buffer.getLong();
            if (version == HELLO && !buffer.hasRemaining()) return new Hello(token, "");
            if (version != PASSWORD_HELLO || !buffer.hasRemaining()) return null;
            try {
                String password = StandardCharsets.UTF_8.newDecoder().decode(buffer).toString();
                return password.length() <= JoinProtection.MAX_PASSWORD_LENGTH ? new Hello(token, password) : null;
            } catch (CharacterCodingException malformed) {
                return null;
            }
        }
    }
}
