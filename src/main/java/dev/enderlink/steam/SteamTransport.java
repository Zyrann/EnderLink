package dev.enderlink.steam;

import com.sun.jna.Memory;
import com.sun.jna.Pointer;
import dev.enderlink.transport.PeerTransport;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.concurrent.TimeUnit;
import java.util.function.Consumer;

import static dev.enderlink.steam.SteamNative.*;

final class SteamTransport implements PeerTransport<Long> {
    private static final Logger LOGGER = LoggerFactory.getLogger("EnderLink");
    private final int virtualPort;
    private static final int CONFIG_BYTES = 16;
    private static final int CONNECTION_LIMIT = 16;
    private static final int SEND_BUFFER_BYTES = 2 * 1024 * 1024;
    private static final int BUFFER_FULL = 25;

    private final SteamNative api;
    private final Pointer sockets;
    private final Pointer utils;
    private final Map<Integer, SocketStream> streams = new HashMap<>();
    private final Memory info = new Memory(1024);
    private final Memory realTimeStatus = new Memory(SteamMetrics.REALTIME_STATUS_BYTES);
    private boolean diagnosticsAvailable = true;
    private final Notification status = this::onConnectionStatus;
    private Consumer<Stream<Long>> incoming;
    private int listenSocket;

    SteamTransport(SteamNative api, Pointer utils) {
        this(api, utils, 731);
    }

    SteamTransport(SteamNative api, Pointer utils, int virtualPort) {
        this.api = api;
        this.utils = utils;
        this.virtualPort = virtualPort;
        sockets = api.accessor("SteamNetworkingSockets_SteamAPI_v012");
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
            listenSocket = api.number(SOCKETS + "CreateListenSocketP2P", sockets, virtualPort, 3, options);
        }
        if (listenSocket == 0) throw new IOException("Steam couldn't open your world to friends. Try again shortly.");
        this.incoming = incoming;
        LOGGER.info("EnderLink opened its Steam P2P listener.");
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
            handle = api.number(SOCKETS + "ConnectP2P", sockets, identity, virtualPort, 2, options);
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
            logFailure(state, info.getInt(CONNECTION_END_REASON_OFFSET));
            closeHandle(handle);
            return;
        }
        if (state != 1) return;
        long peer = api.steamId(info);
        if (peer == 0 || streams.size() >= CONNECTION_LIMIT) {
            closeHandle(handle);
            return;
        }
        int result = api.number(SOCKETS + "AcceptConnection", sockets, handle);
        if (result != OK) {
            LOGGER.warn("Steam refused the incoming P2P connection (result {}).", result);
            closeHandle(handle);
            return;
        }
        LOGGER.info("Steam delivered an incoming P2P connection to EnderLink.");
        streams.put(handle, new SocketStream(handle, peer, true, incoming, ignored -> {}));
    }

    private boolean readInfo(int handle) {
        return api.truth(SOCKETS + "GetConnectionInfo", sockets, handle, info);
    }

    private int state() {
        return info.getInt(CONNECTION_STATE_OFFSET);
    }

    @Override
    public Map<Long, Metrics> connectionMetrics() {
        var snapshot = new HashMap<Long, Metrics>();
        for (var stream : streams.values()) {
            if (!stream.gameplay) continue;
            Metrics metrics = stream.currentMetrics();
            if (metrics != null) snapshot.put(stream.remotePeer, metrics);
        }
        return Map.copyOf(snapshot);
    }

    private Metrics readMetrics(int handle) {
        if (!diagnosticsAvailable) return null;
        try {
            realTimeStatus.clear();
            int result = api.number(SOCKETS + "GetConnectionRealTimeStatus", sockets, handle, realTimeStatus, 0, null);
            if (result != OK || realTimeStatus.getInt(0) != 3) return null;
            return SteamMetrics.read(realTimeStatus, readInfo(handle) ? info : null);
        } catch (RuntimeException | LinkageError unavailable) {
            diagnosticsAvailable = false;
            LOGGER.warn("Steam could not provide EnderLink network measurements.", unavailable);
            return null;
        }
    }

    String localPingLocation() {
        try (var location = new Memory(SteamMetrics.LOCATION_BYTES);
             var encoded = new Memory(SteamMetrics.LOCATION_STRING_BYTES)) {
            float age = api.function(UTILS + "GetLocalPingLocation").invokeFloat(new Object[]{utils, location});
            if (!Float.isFinite(age) || age < 0) return null;
            encoded.clear();
            api.call(UTILS + "ConvertPingLocationToString", utils, location, encoded, (int) encoded.size());
            String result = encoded.getString(0, StandardCharsets.US_ASCII.name());
            return SteamMetrics.validLocation(result) ? result : null;
        }
    }

    int estimatePing(String first, String second) {
        if (!SteamMetrics.validLocation(first) || !SteamMetrics.validLocation(second)) return -1;
        try (var source = new Memory(SteamMetrics.LOCATION_BYTES);
             var target = new Memory(SteamMetrics.LOCATION_BYTES)) {
            if (!api.truth(UTILS + "ParsePingLocationString", utils, first, source)
                    || !api.truth(UTILS + "ParsePingLocationString", utils, second, target)) return -1;
            return Math.max(-1, api.number(UTILS + "EstimatePingTimeBetweenTwoLocations", utils, source, target));
        }
    }

    @Override
    public void poll() {
        // Listener options register sockets callbacks, which this SDK queues separately from SteamAPI.runCallbacks().
        api.call(SOCKETS + "RunCallbacks", sockets);
        for (SocketStream stream : List.copyOf(streams.values())) {
            if (stream.ready) continue;
            int state = readInfo(stream.handle) ? state() : 0;
            if (state == 3) {
                stream.ready = true;
                LOGGER.info("Steam P2P connected. Relay assigned by Steam: {}", info.getInt(RELAY_POP_OFFSET) != 0);
                stream.connected.accept(stream);
            } else if (state == 0 || state >= 4 || System.nanoTime() - stream.deadline >= 0) {
                int reason = state >= 4 ? info.getInt(CONNECTION_END_REASON_OFFSET) : 0;
                logFailure(state, reason);
                stream.close();
                stream.failed.accept(reason == 0
                        ? "Steam didn't establish the connection in time. Check that both players are online and the world is still shared."
                        : "Steam closed the connection before Minecraft login. Check that both players are online and the world is still shared. Steam code: " + reason);
            }
        }
    }

    private void logFailure(int state, int reason) {
        int relay = api.number(UTILS + "GetRelayNetworkStatus", utils, null);
        LOGGER.warn("Steam P2P setup failed (connection state {}, end reason {}, relay availability {}).", state, reason, relay);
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
        realTimeStatus.close();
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
        private boolean gameplay;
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
            if (closed) throw new ConnectionLost("The Steam connection has closed.");
            if (bytes.length == 0 || bytes.length > MAX_CHUNK_BYTES) throw new IOException("Invalid EnderLink data size.");
            int result = api.number(SOCKETS + "SendMessageToConnection", sockets, handle,
                    bytes, bytes.length, RELIABLE_NO_NAGLE, null);
            if (result == OK) return true;
            if (result == BUFFER_FULL) return false;
            throw connectionError("Steam couldn't send data (result " + result + ").");
        }

        @Override
        public byte[] receive() throws IOException {
            if (closed) throw new ConnectionLost("The Steam connection has closed.");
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
                throw connectionError("The Steam connection has closed.", true);
            }
            return null;
        }

        @Override public Long remotePeer() { return remotePeer; }
        @Override public void markGameplay() { gameplay = true; }
        @Override public Metrics currentMetrics() { return closed ? null : readMetrics(handle); }

        private IOException connectionError(String message) {
            return connectionError(message, false);
        }

        private IOException connectionError(String message, boolean knownLost) {
            if (!readInfo(handle) || state() <= 0) return new ConnectionLost(message);
            if (state() < 4) return knownLost ? new ConnectionLost(message) : new IOException(message);
            int cause = info.getInt(CONNECTION_END_REASON_OFFSET);
            LOGGER.info("Steam connection ended (state {}, reason {}).", state(), cause);
            return new ConnectionLost(cause == 0 ? message : message + " Steam code: " + cause + ".");
        }

        @Override
        public void close() {
            if (closed) return;
            closed = true;
            streams.remove(handle);
            closeHandle(handle);
        }
    }
}
