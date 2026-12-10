package dev.enderlink.transport;

import java.io.IOException;
import java.util.Map;
import java.util.function.Consumer;

public interface PeerTransport<P> extends AutoCloseable {
    int MAX_CHUNK_BYTES = 64 * 1024;
    final class ConnectionLost extends IOException {
        public ConnectionLost(String message) { super(message); }
    }

    enum Route { UNKNOWN, DIRECT, RELAY }

    /** Recent rates, with negative numbers for unavailable measurements. */
    record Metrics(int pingMillis, float inboundLossPercent, float outboundLossPercent,
                   float inboundBytesPerSecond, float outboundBytesPerSecond, Route route, String relay,
                   int pendingReliableBytes) {
        public Metrics(int pingMillis, float inboundLossPercent, float outboundLossPercent,
                       float inboundBytesPerSecond, float outboundBytesPerSecond, Route route, String relay) {
            this(pingMillis, inboundLossPercent, outboundLossPercent, inboundBytesPerSecond,
                    outboundBytesPerSecond, route, relay, -1);
        }
    }
    // All socket calls run on the transport's event loop. A null receive means no data is ready.
    interface Stream<P> extends AutoCloseable {
        boolean send(byte[] bytes) throws IOException;
        byte[] receive() throws IOException;
        P remotePeer();
        default void markGameplay() {}
        /** Sample on the transport event loop. A null result means measurements are unavailable. */
        default Metrics currentMetrics() { return null; }
        @Override void close();
    }

    void listen(Consumer<Stream<P>> incoming) throws IOException;
    void stopListening();
    Runnable connect(P peer, Consumer<Stream<P>> connected, Consumer<String> failed);
    default Map<P, Metrics> connectionMetrics() { return Map.of(); }
    void poll();
    @Override void close();
}
