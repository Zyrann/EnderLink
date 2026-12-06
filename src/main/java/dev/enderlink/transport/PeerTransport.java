package dev.enderlink.transport;

import java.io.IOException;
import java.util.function.Consumer;

public interface PeerTransport extends AutoCloseable {
    // All socket calls run on the transport's event loop. A null receive means no data is ready.
    interface Stream extends AutoCloseable {
        boolean send(byte[] bytes) throws IOException;
        byte[] receive() throws IOException;
        long remotePeer();
        @Override void close();
    }

    void listen(Consumer<Stream> incoming) throws IOException;
    void stopListening();
    void connect(long peer, Consumer<Stream> connected, Consumer<String> failed);
    void poll();
    @Override void close();
}
