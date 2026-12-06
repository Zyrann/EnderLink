package dev.enderlink.steam;

import com.sun.jna.Memory;
import com.sun.jna.Pointer;
import dev.enderlink.transport.PeerTransport;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import java.io.IOException;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.concurrent.TimeUnit;
import java.util.function.Consumer;

import static dev.enderlink.steam.SteamNative.*;

final class SteamTransport implements PeerTransport<Long> {
    private static final Logger LOGGER = LoggerFactory.getLogger("EnderLink");
    private static final int VIRTUAL_PORT = 731;
    private static final int CONFIG_BYTES = 16;
    private static final int CONNECTION_LIMIT = 16;
    private static final int SEND_BUFFER_BYTES = 2 * 1024 * 1024;
    private static final int BUFFER_FULL = 25;

    private final SteamNative api;
    private final Pointer sockets;
    private final Map<Integer, SocketStream> streams = new HashMap<>();
    private final Memory info = new Memory(1024);
    private final Notification status = this::onConnectionStatus;
    private Consumer<Stream<Long>> incoming;
    private int listenSocket;

    SteamTransport(SteamNative api, Pointer utils) {
        this.api = api;
        sockets = api.accessor("SteamNetworkingSockets_SteamAPI_v012");
        api.call(UTILS + "InitRelayNetworkAccess", utils);
    }

    private Memory options(boolean listener) {
        Memory options = new Memory((listener ? 3 : 2) * CONFIG_BYTES);
        options.clear();
        api.call("SteamNetworkingConfigValue_t_SetInt32", options, 9, SEND_BUFFER_BYTES);
        api.call("SteamNetworkingConfigValue_t_SetInt32", options.share(CONFIG_BYTES), 12, 0);
        if (listener) api.call("SteamNetworkingConfigValue_t_SetPtr", options.share(2 * CONFIG_BYTES), 201, status);
        return options;
    }

    @Override
    public void listen(Consumer<Stream<Long>> incoming) throws IOException {
        if (listenSocket != 0) throw new IOException("You already have a world open to friends.");
        try (Memory options = options(true)) {
            listenSocket = api.number(SOCKETS + "CreateListenSocketP2P", sockets, VIRTUAL_PORT, 3, options);
        }
        if (listenSocket == 0) throw new IOException("Steam couldn't open your world to friends. Try again shortly.");
        this.incoming = incoming;
    }

    @Override
    public void stopListening() {
        for (SocketStream stream : List.copyOf(streams.values())) {
            if (stream.inbound) stream.close();
        }
        if (listenSocket != 0) {
            api.truth(SOCKETS + "CloseListenSocket", sockets, listenSocket);
            listenSocket = 0;
        }
        incoming = null;
    }

    @Override
    public Runnable connect(Long peer, Consumer<Stream<Long>> connected, Consumer<String> failed) {
        if (streams.size() >= CONNECTION_LIMIT) {
            failed.accept("Too many EnderLink connections are already open.");
            return () -> {};
        }
        int handle;
        try (Memory identity = api.identity(peer); Memory options = options(false)) {
            handle = api.number(SOCKETS + "ConnectP2P", sockets, identity, VIRTUAL_PORT, 2, options);
        }
        if (handle == 0) {
            failed.accept("Steam couldn't start the connection. Check that the host is online.");
            return () -> {};
        }
        var stream = new SocketStream(handle, peer, false, connected, failed);
        streams.put(handle, stream);
        return stream::close;
    }

    private void onConnectionStatus(Pointer event) {
        int handle = event.getInt(0);
        if (listenSocket == 0 || streams.containsKey(handle) || !readInfo(handle)
                || info.getInt(LISTEN_SOCKET_OFFSET) != listenSocket) return;
        int state = state();
        if (state == 4 || state == 5) {
            closeHandle(handle);
            return;
        }
        if (state != 1) return;
        long peer = api.steamId(info);
        if (peer == 0 || streams.size() >= CONNECTION_LIMIT
                || api.number(SOCKETS + "AcceptConnection", sockets, handle) != OK) {
            closeHandle(handle);
            return;
        }
        streams.put(handle, new SocketStream(handle, peer, true, incoming, ignored -> {}));
    }

    private boolean readInfo(int handle) {
        return api.truth(SOCKETS + "GetConnectionInfo", sockets, handle, info);
    }

    private int state() {
        return info.getInt(CONNECTION_STATE_OFFSET);
    }

    @Override
    public void poll() {
        for (SocketStream stream : List.copyOf(streams.values())) {
            if (stream.ready) continue;
            int state = readInfo(stream.handle) ? state() : 0;
            if (state == 3) {
                stream.ready = true;
                LOGGER.info("Steam P2P connected. Relay assigned by Steam: {}", info.getInt(RELAY_POP_OFFSET) != 0);
                stream.connected.accept(stream);
            } else if (state == 0 || state >= 4 || System.nanoTime() - stream.deadline >= 0) {
                stream.close();
                stream.failed.accept("Steam couldn't reach this host. Check that their world is still open and try again.");
            }
        }
    }

    private void closeHandle(int handle) {
        api.truth(SOCKETS + "CloseConnection", sockets, handle, 0, null, (byte) 1);
    }

    @Override
    public void close() {
        stopListening();
        for (SocketStream stream : List.copyOf(streams.values())) {
            stream.close();
            if (!stream.ready) stream.failed.accept("Steam disconnected. Sign in and try joining again.");
        }
        info.close();
    }

    private final class SocketStream implements Stream<Long> {
        private final int handle;
        private final long remotePeer;
        private final boolean inbound;
        private final Consumer<Stream<Long>> connected;
        private final Consumer<String> failed;
        private final long deadline = System.nanoTime() + TimeUnit.SECONDS.toNanos(15);
        private final Pointer[] messages = new Pointer[1];
        private boolean ready;
        private boolean closed;

        private SocketStream(int handle, long remotePeer, boolean inbound,
                             Consumer<Stream<Long>> connected, Consumer<String> failed) {
            this.handle = handle;
            this.remotePeer = remotePeer;
            this.inbound = inbound;
            this.connected = connected;
            this.failed = failed;
        }

        @Override
        public boolean send(byte[] bytes) throws IOException {
            if (closed) throw new IOException("The Steam connection has closed.");
            if (bytes.length == 0 || bytes.length > MAX_CHUNK_BYTES) throw new IOException("Invalid EnderLink data size.");
            int result = api.number(SOCKETS + "SendMessageToConnection", sockets, handle,
                    bytes, bytes.length, RELIABLE_NO_NAGLE, null);
            if (result == OK) return true;
            if (result == BUFFER_FULL) return false;
            throw new IOException("Steam couldn't send data. The connection may have closed.");
        }

        @Override
        public byte[] receive() throws IOException {
            if (closed) throw new IOException("The Steam connection has closed.");
            int count = api.number(SOCKETS + "ReceiveMessagesOnConnection", sockets, handle, messages, 1);
            if (count == 1) {
                Pointer message = messages[0];
                try {
                    int length = message.getInt(8);
                    if (length <= 0 || length > MAX_CHUNK_BYTES) throw new IOException("The peer sent an invalid EnderLink message.");
                    return message.getPointer(0).getByteArray(0, length);
                } finally {
                    api.call("SteamNetworkingMessage_t_Release", message);
                }
            }
            if (count < 0 || !readInfo(handle) || state() >= 4 || state() <= 0) {
                throw new IOException("The Steam connection has closed.");
            }
            return null;
        }

        @Override public Long remotePeer() { return remotePeer; }

        @Override
        public void close() {
            if (closed) return;
            closed = true;
            streams.remove(handle);
            closeHandle(handle);
        }
    }
}
