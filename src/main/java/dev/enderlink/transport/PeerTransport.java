package dev.enderlink.transport;

import java.io.IOException;
import java.util.function.Consumer;

public interface PeerTransport<P> extends AutoCloseable {
    int MAX_CHUNK_BYTES = 64 * 1024;
    // All socket calls run on the transport's event loop. A null receive means no data is ready.
    interface Stream<P> extends AutoCloseable {
        boolean send(byte[] bytes) throws IOException;
        byte[] receive() throws IOException;
        P remotePeer();
        @Override void close();
    }

    void listen(Consumer<Stream<P>> incoming) throws IOException;
    void stopListening();
    Runnable connect(P peer, Consumer<Stream<P>> connected, Consumer<String> failed);
    void poll();
    @Override void close();
}
