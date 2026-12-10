package dev.enderlink.client;

import dev.enderlink.eos.EosPlatform;
import dev.enderlink.eos.EosTransport;
import dev.enderlink.steam.SteamService;
import dev.enderlink.transport.JoinCode;
import dev.enderlink.transport.PeerIdentity;
import dev.enderlink.transport.PeerTransport;
import dev.enderlink.world.JoinProtection;
import net.minecraft.client.MinecraftClient;
import net.minecraft.client.gui.screen.ConfirmScreen;
import net.minecraft.text.Text;

import java.io.IOException;
import java.nio.ByteBuffer;
import java.nio.charset.StandardCharsets;
import java.nio.file.Path;
import java.util.HashMap;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.TimeUnit;
import java.util.function.Consumer;
import java.util.function.BiConsumer;

final class TransportManager implements AutoCloseable {
    enum Mode {
        AUTO("Auto"), STEAM("Steam Relay"), EPIC("Epic P2P");
        final String label;
        Mode(String label) { this.label = label; }
        Mode next() { return values()[(ordinal() + 1) % values().length]; }
        private static final String FILE = "enderlink-transport.txt";
        static Mode load(Path world) {
            var file = world.resolve(FILE);
            try {
                if (!java.nio.file.Files.isRegularFile(file) || java.nio.file.Files.size(file) > 24) return AUTO;
                return valueOf(java.nio.file.Files.readString(file).strip());
            } catch (IOException | IllegalArgumentException error) {
                return AUTO;
            }
        }
        void save(Path world) throws IOException {
            var temp = java.nio.file.Files.createTempFile(world, ".enderlink-transport-", ".tmp");
            try {
                java.nio.file.Files.writeString(temp, name() + "\n");
                java.nio.file.Files.move(temp, world.resolve(FILE), java.nio.file.StandardCopyOption.ATOMIC_MOVE,
                        java.nio.file.StandardCopyOption.REPLACE_EXISTING);
            } finally {
                java.nio.file.Files.deleteIfExists(temp);
            }
        }
    }

    private static final int MAX_PENDING = 4;
    private static final byte ACCEPTED = 1, REFUSED = 2, PASSWORD = 3;
    private static final int PROOF_MAGIC = 0x454c4152;
    private static final UUID NO_PROOF = new UUID(0, 0);
    private static final int HELLO_HEADER = 17;
    private final SteamService steam;
    private final EosPlatform epic;
    private final Map<String, Boolean> approved = new HashMap<>();
    private record ProofKey(String epic, UUID nonce) {}
    private record Proof(PeerIdentity steam, long at) {}
    private final ConcurrentHashMap<ProofKey, Proof> proofs = new ConcurrentHashMap<>();
    private volatile EosTransport eos;
    private volatile Map<String, PeerTransport.Metrics> latest = Map.of();
    private volatile boolean sharing;
    private int pending;

    TransportManager(SteamService steam, Path gameDir) {
        this.steam = steam;
        epic = new EosPlatform(gameDir);
    }

    boolean sharing() { return sharing; }
    io.netty.channel.EventLoop epicLoop() { return epic.loop(); }
    Map<String, PeerTransport.Metrics> metrics() { return latest; }
    String code() {
        var steamId = steam.hosting() && steam.localPeer() != 0 ? PeerIdentity.steam(steam.localPeer()) : null;
        var epicId = sharing && epic.localUserId() != null ? PeerIdentity.epic(epic.localUserId()) : null;
        if (steamId != null) return new JoinCode(steamId, epicId).toString();
        return epicId == null ? "" : new JoinCode(epicId).toString();
    }

    CompletableFuture<PeerIdentity> startEpic() {
        return epic.start().thenApplyAsync(id -> {
            if (eos == null) {
                try {
                    var transport = new EosTransport(epic, ignored -> sharing);
                    try {
                        transport.relayPolicy(EosTransport.RelayPolicy.ALLOW_RELAY);
                    } catch (IOException error) {
                        transport.close();
                        throw error;
                    }
                    eos = transport;
                } catch (IOException error) {
                    throw new java.util.concurrent.CompletionException(error);
                }
                epic.beforeRelease(() -> {
                    if (eos != null) eos.close();
                    eos = null;
                    latest = Map.of();
                    sharing = false;
                    approved.clear();
                    steam.publishEpicRoute("");
                });
                tick(0);
            }
            return PeerIdentity.epic(id);
        }, epic.loop());
    }

    private void tick(int counter) {
        if (eos == null || epic.loop().isShuttingDown()) return;
        eos.poll();
        if (counter % 50 == 0) latest = eos.connectionMetrics();
        epic.loop().schedule(() -> tick(counter + 1), 2, TimeUnit.MILLISECONDS);
    }

    void host(MinecraftClient client, JoinProtection access, boolean steamAvailable,
              BiConsumer<PeerTransport.Stream<String>, PeerIdentity> connected,
              Consumer<String> result) {
        epic.loop().execute(() -> {
            try {
                if (eos == null) throw new IOException("Epic P2P isn't signed in.");
                if (!steamAvailable && steamRestricted(access)) {
                    throw new IOException("This world's Steam member list requires Steam. Use an empty member list for Epic host approvals.");
                }
                eos.listen(stream -> approve(client, stream, access, connected));
                sharing = true;
                if (steamAvailable) steam.publishEpicRoute(epic.localUserId());
                result.accept("Your Epic world is shared. Copy its join code in Host setup.");
            } catch (IOException | RuntimeException e) { result.accept(reason(e)); }
        });
    }

    private static boolean steamRestricted(JoinProtection access) {
        return access.mode() == JoinProtection.Mode.STEAM_WHITELIST
                || access.membersOnly() && !access.whitelist().isEmpty();
    }

    boolean acceptProof(long steamId, byte[] packet) {
        if (packet.length != 52 || ByteBuffer.wrap(packet).getInt() != PROOF_MAGIC) return false;
        var input = ByteBuffer.wrap(packet).position(4);
        var nonce = new UUID(input.getLong(), input.getLong());
        byte[] raw = new byte[32];
        input.get(raw);
        long now = System.nanoTime();
        proofs.values().removeIf(proof -> now - proof.at() >= TimeUnit.SECONDS.toNanos(30));
        try {
            var epicId = PeerIdentity.epic(new String(raw, StandardCharsets.US_ASCII)).id();
            if (sharing && proofs.size() < 64 && !nonce.equals(NO_PROOF)) {
                proofs.putIfAbsent(new ProofKey(epicId, nonce), new Proof(PeerIdentity.steam(steamId), now));
            }
        } catch (IllegalArgumentException ignored) { }
        return true;
    }

    private void approve(MinecraftClient client, PeerTransport.Stream<String> stream, JoinProtection access,
                         BiConsumer<PeerTransport.Stream<String>, PeerIdentity> connected) {
        if (++pending > MAX_PENDING) {
            pending--;
            stream.close();
            return;
        }
        var identity = new java.util.concurrent.atomic.AtomicReference<>(PeerIdentity.epic(stream.remotePeer()));
        new Admission(stream, true, "", NO_PROOF, ignored -> connected.accept(stream, identity.get()), ignored -> {}, ignored -> {}) {
            private CompletableFuture<Boolean> permission;
            private CompletableFuture<Boolean> passwordCheck;
            @Override byte hostReply(byte[] request) throws IOException {
                if (!sharing || request.length < HELLO_HEADER
                        || request.length > HELLO_HEADER + JoinProtection.MAX_PASSWORD_LENGTH * 4 || request[0] != ACCEPTED) return REFUSED;
                String id = stream.remotePeer();
                var body = ByteBuffer.wrap(request).position(1);
                var nonce = new UUID(body.getLong(), body.getLong());
                if (!nonce.equals(NO_PROOF)) {
                    var proof = proofs.remove(new ProofKey(id, nonce));
                    if (proof == null) return 0;
                    if (System.nanoTime() - proof.at() >= TimeUnit.SECONDS.toNanos(30)) return REFUSED;
                    identity.set(proof.steam());
                    return ACCEPTED; // The matching Steam admission already checked membership and password.
                }
                if (steamRestricted(access)) return REFUSED;
                if (permission == null) {
                    if (approved.containsKey(id)) permission = CompletableFuture.completedFuture(true);
                    else {
                        permission = new CompletableFuture<>();
                        client.execute(() -> {
                            if (!sharing || client.world == null || permission.isDone()
                                    || client.currentScreen instanceof ConfirmScreen) {
                                permission.complete(false);
                                return;
                            }
                            var back = client.currentScreen;
                            client.setScreen(new ConfirmScreen(allowed -> {
                                client.setScreen(back);
                                permission.complete(allowed);
                            }, Text.literal("Accept Epic join request?"), Text.literal("A player using Epic ID " + id
                                    + " entered your join code.")));
                        });
                    }
                }
                if (!permission.isDone()) return 0;
                if (!permission.resultNow()) return REFUSED;
                if (approved.size() < 64) approved.put(id, true);
                if (!access.hasPassword()) return ACCEPTED;
                if (passwordCheck == null) {
                    String password = new String(request, HELLO_HEADER, request.length - HELLO_HEADER, StandardCharsets.UTF_8);
                    if (password.isEmpty()) return PASSWORD;
                    passwordCheck = CompletableFuture.supplyAsync(() -> access.matchesPassword(password));
                }
                return passwordCheck.isDone() ? passwordCheck.resultNow() ? ACCEPTED : PASSWORD : 0;
            }
            @Override void completed() {
                pending--;
                if (permission != null) permission.complete(false);
            }
        }.run();
    }

    JoiningScreen.Route route(PeerIdentity peer) {
        if (peer.backend() == PeerIdentity.Backend.STEAM) return JoiningScreen.Route.steam(steam, peer.steamId());
        return epicRoute(peer, NO_PROOF);
    }

    JoiningScreen.Route route(JoinCode code) {
        if (code.alternate() == null) return route(code.peer());
        if (!steam.status().ready()) return route(code.alternate());
        return new JoiningScreen.Route("the fastest available route", (password, connected, failed, passwordNeeded) -> {
            var dial = new FastDial(code, password, connected, failed, passwordNeeded);
            epic.loop().execute(dial::start);
            return () -> epic.loop().execute(dial::cancel);
        });
    }

    private final class FastDial {
        private final JoinCode code;
        private final String password;
        private final Consumer<JoiningScreen.Link> connected;
        private final Consumer<String> failed, passwordNeeded;
        private final UUID nonce = UUID.randomUUID();
        private final Runnable[] cancellations = {() -> {}, () -> {}};
        private final Candidate[] candidates = new Candidate[2];
        private final boolean[] answered = new boolean[2];
        private boolean started, done;
        private String reason = "Neither Steam nor Epic could reach the host.";
        private String passwordPrompt;
        private java.util.concurrent.ScheduledFuture<?> selection;

        FastDial(JoinCode code, String password, Consumer<JoiningScreen.Link> connected,
                 Consumer<String> failed, Consumer<String> passwordNeeded) {
            this.code = code;
            this.password = password;
            this.connected = connected;
            this.failed = failed;
            this.passwordNeeded = passwordNeeded;
        }

        void start() {
            if (done) return;
            startEpic().whenCompleteAsync((id, error) -> dial(id), epic.loop());
            epic.loop().schedule(() -> dial(null), 5, TimeUnit.SECONDS);
        }

        private void dial(PeerIdentity localEpic) {
            if (started || done) return;
            started = true;
            var steamRoute = JoiningScreen.Route.steam(steam, code.peer().steamId());
            cancellations[0] = steamRoute.connector().dial(password, link -> {
                if (localEpic == null) sample(0, link);
                else {
                    byte[] proof = ByteBuffer.allocate(52).putInt(PROOF_MAGIC).putLong(nonce.getMostSignificantBits())
                            .putLong(nonce.getLeastSignificantBits()).put(localEpic.id().getBytes(StandardCharsets.US_ASCII)).array();
                    sendProof(link, proof, System.nanoTime() + TimeUnit.SECONDS.toNanos(1));
                }
            }, message -> rejected(0, message, false), message -> rejected(0, message, true));
            if (localEpic == null) answered[1] = true;
            else cancellations[1] = epicRoute(code.alternate(), nonce).connector().dial(password,
                    link -> sample(1, link), message -> rejected(1, message, false),
                    message -> rejected(1, message, true));
            epic.loop().schedule(this::finish, 48, TimeUnit.SECONDS);
        }

        private void sendProof(JoiningScreen.Link link, byte[] packet, long deadline) {
            try {
                if (link.stream().send(packet) || System.nanoTime() - deadline >= 0) sample(0, link);
                else link.loop().schedule(() -> sendProof(link, packet, deadline), 10, TimeUnit.MILLISECONDS);
            } catch (IOException error) {
                rejected(0, reason(error), false);
            }
        }

        private void sample(int index, JoiningScreen.Link link) {
            long deadline = System.nanoTime() + TimeUnit.MILLISECONDS.toNanos(1500);
            sample(index, link, deadline);
        }

        private void sample(int index, JoiningScreen.Link link, long deadline) {
            PeerTransport.Metrics metrics;
            try {
                metrics = link.stream().currentMetrics();
            } catch (RuntimeException | LinkageError unavailable) {
                metrics = null;
            }
            int ping = metrics == null ? -1 : metrics.pingMillis();
            if (ping < 0 && System.nanoTime() - deadline < 0) {
                link.loop().schedule(() -> sample(index, link, deadline), 100, TimeUnit.MILLISECONDS);
                return;
            }
            epic.loop().execute(() -> {
                if (done) {
                    link.loop().execute(link.stream()::close);
                    return;
                }
                candidates[index] = new Candidate(link, ping);
                answered[index] = true;
                if (answered[0] && answered[1]) finish();
                else if (selection == null) selection = epic.loop().schedule(this::finish, 3, TimeUnit.SECONDS);
            });
        }

        private void rejected(int index, String error, boolean needsPassword) {
            epic.loop().execute(() -> {
                if (done) return;
                answered[index] = true;
                if (index == 0) {
                    reason = error;
                    // Without Steam admission, this linked Epic attempt cannot prove the player's identity.
                    if (candidates[0] == null && candidates[1] == null) answered[1] = true;
                }
                if (needsPassword) passwordPrompt = error;
                if (answered[0] && answered[1]) finish();
            });
        }

        private void finish() {
            if (done) return;
            int winner = chooseRoute(candidates[0] != null, candidates[0] == null ? -1 : candidates[0].ping(),
                    candidates[1] != null, candidates[1] == null ? -1 : candidates[1].ping());
            done = true;
            if (selection != null) selection.cancel(false);
            for (int i = 0; i < candidates.length; i++) if (i != winner) cancellations[i].run();
            if (winner >= 0) {
                var link = candidates[winner].link();
                link.loop().execute(() -> connected.accept(link));
            } else if (passwordPrompt != null) passwordNeeded.accept(passwordPrompt);
            else failed.accept(reason);
        }

        void cancel() {
            if (selection != null) selection.cancel(false);
            done = true;
            for (var cancellation : cancellations) cancellation.run();
        }
    }

    private record Candidate(JoiningScreen.Link link, int ping) {}

    static int chooseRoute(boolean steamReady, int steamPing, boolean epicReady, int epicPing) {
        if (!steamReady) return epicReady ? 1 : -1;
        if (epicReady && epicPing >= 0 && (steamPing < 0 || epicPing < steamPing)) return 1;
        return 0;
    }

    private JoiningScreen.Route epicRoute(PeerIdentity peer, UUID nonce) {
        return new JoiningScreen.Route("Epic P2P", (password, connected, failed, passwordNeeded) -> {
            var task = new EpicDial();
            startEpic().whenCompleteAsync((id, error) -> {
                if (task.cancelled) return;
                if (error != null) {
                    failed.accept(reason(error));
                    return;
                }
                if (id.id().equals(peer.id())) {
                    failed.accept("This is your own Epic join code.");
                    return;
                }
                task.cancel = eos.connect(peer.id(), stream -> {
                    if (task.cancelled) stream.close();
                    else new Admission(stream, false, password, nonce,
                            admitted -> connected.accept(new JoiningScreen.Link(epic.loop(), admitted, null, 0)),
                            failed, passwordNeeded).run();
                }, failed);
            }, epic.loop());
            return () -> {
                task.cancelled = true;
                if (!epic.loop().isShuttingDown()) epic.loop().execute(() -> task.cancel.run());
            };
        });
    }

    private static final class EpicDial {
        volatile boolean cancelled;
        volatile Runnable cancel = () -> {};
    }

    private class Admission implements Runnable {
        private final PeerTransport.Stream<String> stream;
        private final boolean host;
        private final Consumer<PeerTransport.Stream<?>> connected;
        private final Consumer<String> failed;
        private final Consumer<String> passwordNeeded;
        private byte[] message;
        private byte reply;
        private final long deadline = System.nanoTime() + TimeUnit.SECONDS.toNanos(45);
        private long closingAt;

        Admission(PeerTransport.Stream<String> stream, boolean host, String password, UUID nonce,
                  Consumer<PeerTransport.Stream<?>> connected, Consumer<String> failed, Consumer<String> passwordNeeded) {
            this.stream = stream;
            this.host = host;
            this.connected = connected;
            this.failed = failed;
            this.passwordNeeded = passwordNeeded;
            if (!host) {
                byte[] bytes = password.getBytes(StandardCharsets.UTF_8);
                message = ByteBuffer.allocate(HELLO_HEADER + bytes.length).put(ACCEPTED)
                        .putLong(nonce.getMostSignificantBits()).putLong(nonce.getLeastSignificantBits()).put(bytes).array();
                java.util.Arrays.fill(bytes, (byte) 0);
            }
        }

        byte hostReply(byte[] request) throws IOException { return REFUSED; }
        void completed() {}

        @Override public void run() {
            try {
                long now = System.nanoTime();
                if (closingAt != 0 && now - closingAt >= 0) {
                    stream.close();
                    completed();
                    return;
                }
                if (now - deadline >= 0) throw new IOException("The Epic host didn't approve the connection in time.");
                if (host) {
                    if (closingAt == 0 && hostStep(now)) return;
                } else {
                    if (message != null && stream.send(message)) clearMessage();
                    if (message == null) {
                        byte[] response = stream.receive();
                        if (response != null) {
                            if (response.length != 1) throw new IOException("Invalid Epic join reply.");
                            if (response[0] == ACCEPTED) connected.accept(stream);
                            else {
                                stream.close();
                                if (response[0] == PASSWORD) passwordNeeded.accept("Enter the host's world password.");
                                else failed.accept("The host didn't approve this Epic join request.");
                            }
                            return;
                        }
                    }
                }
                epic.loop().schedule(this, 10, TimeUnit.MILLISECONDS);
            } catch (IOException | RuntimeException e) {
                clearMessage();
                stream.close();
                completed();
                failed.accept(reason(e));
            }
        }

        private boolean hostStep(long now) throws IOException {
            if (reply == 0) {
                if (message == null) message = stream.receive();
                if (message == null || message.length == 0) return false;
                reply = hostReply(message);
                if (reply == 0) return false;
                clearMessage();
            }
            if (!stream.send(new byte[]{reply})) return false;
            if (reply != ACCEPTED) {
                closingAt = now + TimeUnit.SECONDS.toNanos(2);
                return false;
            }
            connected.accept(stream);
            completed();
            return true;
        }

        private void clearMessage() {
            if (message != null) java.util.Arrays.fill(message, (byte) 0);
            message = null;
        }
    }

    void stopHosting() {
        sharing = false;
        proofs.clear();
        steam.publishEpicRoute("");
        if (!epic.loop().isShuttingDown()) epic.loop().execute(() -> {
            if (eos != null) eos.stopListening();
            approved.clear();
        });
    }

    static String reason(Throwable error) {
        Throwable cause = error instanceof java.util.concurrent.CompletionException && error.getCause() != null
                ? error.getCause() : error;
        return cause.getMessage() == null ? "Epic P2P couldn't complete the request. See latest.log." : cause.getMessage();
    }

    @Override public void close() {
        stopHosting();
        if (!epic.loop().isShuttingDown()) epic.loop().execute(() -> {
            if (eos != null) eos.close();
            eos = null;
            latest = Map.of();
            epic.close();
        });
    }
}
