package dev.enderlink.eos;

import dev.enderlink.transport.PeerTransport;

import java.io.IOException;
import java.security.SecureRandom;
import java.util.ArrayDeque;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.concurrent.TimeUnit;
import java.util.function.Consumer;
import java.util.function.LongSupplier;
import java.util.function.Predicate;

/** EOS ReliableOrdered transport. Construct, connect, poll, and close it on the platform event loop. */
public final class EosTransport implements PeerTransport<String> {
    static final byte DATA_CHANNEL = 74;
    static final byte ECHO_CHANNEL = 75;
    private static final int MAX_LINKS = 16;
    private static final int MAX_QUEUED_BYTES = 2 * 1024 * 1024;
    private static final int MAX_QUEUE_CHUNKS = 512;
    private static final long CONNECTION_WAIT = TimeUnit.SECONDS.toNanos(15);
    private static final long ECHO_PERIOD = TimeUnit.MILLISECONDS.toNanos(750);
    private static final long ECHO_EXPIRY = TimeUnit.SECONDS.toNanos(3);
    private static final SecureRandom NONCES = new SecureRandom();

    public enum RelayPolicy { DIRECT_ONLY, ALLOW_RELAY, FORCE_RELAY }

    /** Native queue values are for the EOS platform, across its peers. */
    public record PacketQueue(long incomingBytes, long incomingPackets, long outgoingBytes, long outgoingPackets) {}

    record Packet(String peer, byte[] bytes) {}

    interface Listener {
        boolean requested(String peer);
        void route(String peer, Route route);
        void closed(String peer, int reason);
    }

    interface PacketIo extends AutoCloseable {
        void register(Listener listener) throws IOException;
        boolean accept(String peer) throws IOException;
        boolean send(String peer, byte channel, byte[] bytes, boolean autoConnect) throws IOException;
        Packet receive(byte channel) throws IOException;
        void close(String peer);
        PacketQueue queueInfo() throws IOException;
        void relayPolicy(RelayPolicy policy) throws IOException;
        @Override void close();
    }

    private final PacketIo io;
    private final Predicate<String> allowInbound;
    private final LongSupplier clock;
    private final Map<String, Link> links = new LinkedHashMap<>();
    private Consumer<Stream<String>> listener;
    private boolean closed;

    public EosTransport(EosPlatform platform, Predicate<String> allowInbound) throws IOException {
        this(new EosP2p(platform), allowInbound, System::nanoTime);
    }

    EosTransport(PacketIo io, Predicate<String> allowInbound, LongSupplier clock) throws IOException {
        this.io = io;
        this.allowInbound = allowInbound;
        this.clock = clock;
        try {
            io.register(new Listener() {
                @Override public boolean requested(String peer) { return acceptRequest(peer); }
                @Override public void route(String peer, Route route) { changeRoute(peer, route); }
                @Override public void closed(String peer, int reason) { closeFromSdk(peer, reason); }
            });
        } catch (IOException | RuntimeException failure) {
            io.close();
            throw failure;
        }
    }

    public PacketQueue queueInfo() throws IOException { return io.queueInfo(); }

    /** Applies to new EOS connections and reconnects, as specified by EOS_P2P_SetRelayControl. */
    public void relayPolicy(RelayPolicy policy) throws IOException { io.relayPolicy(policy); }

    @Override public void listen(Consumer<Stream<String>> incoming) throws IOException {
        if (closed) throw new IOException("The EOS connection service is closed.");
        if (listener != null) throw new IOException("A world is already open over EOS.");
        listener = incoming;
    }

    @Override public void stopListening() {
        listener = null;
        for (Link link : List.copyOf(links.values())) if (link.inbound) link.close();
    }

    @Override public Runnable connect(String peer, Consumer<Stream<String>> connected, Consumer<String> failed) {
        if (closed || links.size() >= MAX_LINKS || links.containsKey(peer)) {
            failed.accept("EnderLink couldn't open another EOS connection.");
            return () -> {};
        }
        long session;
        do {
            session = NONCES.nextLong();
        } while (session == 0);
        var link = new Link(peer, session, false, connected, failed);
        links.put(peer, link);
        return link::close;
    }

    private boolean acceptRequest(String peer) {
        if (closed) return false;
        if (links.containsKey(peer)) return true;
        if (listener == null || links.size() >= MAX_LINKS || !allowInbound.test(peer)) return false;
        links.put(peer, new Link(peer, 0, true, listener, ignored -> {}));
        return true;
    }

    private void changeRoute(String peer, Route route) {
        var link = links.get(peer);
        if (link != null) link.route = route;
    }

    private void closeFromSdk(String peer, int reason) {
        var link = links.get(peer);
        if (link != null) link.end("The EOS connection closed (code " + reason + ").", false);
    }

    @Override public void poll() {
        if (closed) return;
        long now = clock.getAsLong();
        try {
            readPackets(ECHO_CHANNEL, 32, now);
            readPackets(DATA_CHANNEL, 128, now);
        } catch (IOException error) {
            for (Link link : List.copyOf(links.values())) link.end(error.getMessage(), true);
        }
        for (Link link : List.copyOf(links.values())) {
            try {
                link.pump(now);
            } catch (IOException error) {
                link.end(error.getMessage(), true);
            }
        }
    }

    private void readPackets(byte channel, int limit, long now) throws IOException {
        for (int i = 0; i < limit; i++) {
            Packet packet = io.receive(channel);
            if (packet == null) return;
            Link link = links.get(packet.peer());
            if (link == null) continue;
            try {
                link.read(channel, EosStreamFrame.read(packet.bytes()), now);
            } catch (IOException error) {
                link.end(error.getMessage(), true);
            }
        }
    }

    @Override public Map<String, Metrics> connectionMetrics() {
        var result = new LinkedHashMap<String, Metrics>();
        for (Link link : links.values()) {
            if (link.ready) result.put(link.peer, link.currentMetrics());
        }
        return Map.copyOf(result);
    }

    @Override public void close() {
        if (closed) return;
        closed = true;
        listener = null;
        for (Link link : List.copyOf(links.values())) link.end("The EOS connection service closed.", true);
        io.close();
    }

    private final class Link implements Stream<String> {
        private final String peer;
        private final boolean inbound;
        private final Consumer<Stream<String>> connected;
        private final Consumer<String> failed;
        private final long connectDeadline = clock.getAsLong() + CONNECTION_WAIT;
        private final ArrayDeque<byte[]> outgoing = new ArrayDeque<>();
        private final ArrayDeque<byte[]> incoming = new ArrayDeque<>();
        private long session;
        private boolean openingSent;
        private boolean ready;
        private String closedReason;
        private byte[] partial;
        private int received, sent, queuedIn, queuedOut;
        private Route route = Route.UNKNOWN;
        private int pingMillis = -1;
        private int pingSequence;
        private long pingSent;
        private long lastMeasure = clock.getAsLong();
        private long nextPing = lastMeasure;
        private long bytesReceived, bytesSent;
        private float receiveRate, sendRate;

        Link(String peer, long session, boolean inbound, Consumer<Stream<String>> connected, Consumer<String> failed) {
            this.peer = peer;
            this.session = session;
            this.inbound = inbound;
            this.connected = connected;
            this.failed = failed;
        }

        void pump(long now) throws IOException {
            if (closedReason != null) return;
            if (!ready) {
                if (now - connectDeadline >= 0) {
                    end("EOS couldn't connect in time. Check that your friend is online and sharing.", true);
                } else if (!inbound && !openingSent) {
                    if (!io.accept(peer)) throw new IOException("EOS couldn't open this peer connection.");
                    openingSent = io.send(peer, DATA_CHANNEL, EosStreamFrame.control(EosStreamFrame.OPEN, session), true);
                } else if (inbound && session != 0
                        && io.send(peer, DATA_CHANNEL, EosStreamFrame.control(EosStreamFrame.ACCEPT, session), false)) {
                    opened();
                }
                return;
            }
            if (now - nextPing >= 0 && (pingSent == 0 || now - pingSent >= ECHO_EXPIRY)) {
                if (pingSent != 0) pingMillis = -1;
                if (io.send(peer, ECHO_CHANNEL, EosStreamFrame.control(EosStreamFrame.PING, session, ++pingSequence), false)) {
                    pingSent = now;
                    nextPing = now + ECHO_PERIOD;
                }
            }
            for (int i = 0; i < 12; i++) {
                byte[] chunk = outgoing.peek();
                if (chunk == null || !io.send(peer, DATA_CHANNEL, EosStreamFrame.fragment(session, chunk, sent), false)) break;
                int length = Math.min(EosStreamFrame.FRAGMENT_BYTES, chunk.length - sent);
                sent += length;
                bytesSent += length;
                if (sent == chunk.length) {
                    outgoing.removeFirst();
                    queuedOut -= chunk.length;
                    sent = 0;
                }
            }
            long elapsed = now - lastMeasure;
            if (elapsed >= TimeUnit.SECONDS.toNanos(1)) {
                double seconds = elapsed / 1_000_000_000.0;
                receiveRate = (float) (bytesReceived / seconds);
                sendRate = (float) (bytesSent / seconds);
                bytesReceived = bytesSent = 0;
                lastMeasure = now;
            }
        }

        void read(byte channel, EosStreamFrame frame, long now) throws IOException {
            if (!ready) {
                if (channel != DATA_CHANNEL) return;
                if (inbound && frame.kind() == EosStreamFrame.OPEN && session == 0) session = frame.session();
                if (!inbound && frame.kind() == EosStreamFrame.ACCEPT && session == frame.session()) opened();
                return;
            }
            if (frame.session() != session) return;
            if (channel == ECHO_CHANNEL) {
                if (frame.kind() == EosStreamFrame.PING) {
                    io.send(peer, ECHO_CHANNEL, EosStreamFrame.control(EosStreamFrame.PONG, session, frame.totalLength()), false);
                } else if (frame.kind() == EosStreamFrame.PONG && pingSent != 0 && frame.totalLength() == pingSequence) {
                    pingMillis = (int) TimeUnit.NANOSECONDS.toMillis(now - pingSent);
                    pingSent = 0;
                }
                return;
            }
            if (frame.kind() != EosStreamFrame.DATA) return;
            if (partial == null && frame.offset() == 0) {
                if (queuedIn + frame.totalLength() > MAX_QUEUED_BYTES || incoming.size() >= MAX_QUEUE_CHUNKS) {
                    throw new IOException("The EOS connection received more Minecraft data than it could queue.");
                }
                partial = new byte[frame.totalLength()];
            }
            if (partial == null || frame.offset() != received || frame.totalLength() != partial.length) {
                throw EosStreamFrame.invalid();
            }
            System.arraycopy(frame.payload(), 0, partial, received, frame.payload().length);
            received += frame.payload().length;
            bytesReceived += frame.payload().length;
            if (received == partial.length) {
                incoming.addLast(partial);
                queuedIn += received;
                partial = null;
                received = 0;
            }
        }

        private void opened() {
            ready = true;
            nextPing = clock.getAsLong();
            connected.accept(this);
        }

        @Override public boolean send(byte[] bytes) throws IOException {
            if (!ready || closedReason != null) throw new ConnectionLost(closedReason == null
                    ? "The EOS connection is not ready." : closedReason);
            if (bytes.length < 1 || bytes.length > MAX_CHUNK_BYTES) throw new IOException("Invalid EnderLink data size.");
            if (queuedOut + bytes.length > MAX_QUEUED_BYTES || outgoing.size() >= MAX_QUEUE_CHUNKS) return false;
            outgoing.addLast(bytes.clone());
            queuedOut += bytes.length;
            return true;
        }

        @Override public byte[] receive() throws IOException {
            byte[] data = incoming.pollFirst();
            if (data != null) queuedIn -= data.length;
            else if (closedReason != null) throw new ConnectionLost(closedReason);
            return data;
        }

        @Override public String remotePeer() { return peer; }

        @Override public Metrics currentMetrics() {
            return new Metrics(pingMillis, -1, -1, receiveRate, sendRate, route, route == Route.RELAY ? "EOS relay" : "");
        }

        private void end(String reason, boolean closeSdk) {
            if (closedReason != null) return;
            closedReason = reason;
            links.remove(peer, this);
            partial = null;
            outgoing.clear();
            if (closeSdk) io.close(peer);
            if (!ready && !inbound) failed.accept(reason);
        }

        @Override public void close() {
            if (closedReason != null) return;
            closedReason = "The EOS connection closed.";
            links.remove(peer, this);
            partial = null;
            outgoing.clear();
            incoming.clear();
            io.close(peer);
        }
    }
}
