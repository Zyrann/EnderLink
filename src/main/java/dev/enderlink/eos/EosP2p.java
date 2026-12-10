package dev.enderlink.eos;

import com.sun.jna.Memory;
import com.sun.jna.Pointer;
import dev.enderlink.transport.PeerIdentity;
import dev.enderlink.transport.PeerTransport;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import java.io.IOException;
import java.util.LinkedHashMap;

/** Windows x64 ABI for the EOS C SDK P2P interfaces. All methods run on the EOS event loop. */
final class EosP2p implements EosTransport.PacketIo {
    private static final Logger LOG = LoggerFactory.getLogger("EnderLink");
    private static final String PREFIX = "EOS_P2P_";
    private static final String SOCKET_NAME = "EnderLinkGameV1";
    private static final int SUCCESS = 0, NO_CONNECTION = 1, NOT_FOUND = 18, LIMIT_EXCEEDED = 22;
    private static final int PUID_CACHE_LIMIT = 32;

    private final EosNative api;
    private final Pointer p2p;
    private final Pointer localUser;
    private final Memory socket = memory(40);
    private final Memory send = memory(64);
    private final Memory receive = memory(32);
    private final Memory channel = memory(1);
    private final Memory sender = memory(8);
    private final Memory senderSocket = memory(40);
    private final Memory receivedChannel = memory(1);
    private final Memory length = memory(4);
    private final Memory data = memory(EosStreamFrame.PACKET_BYTES);
    private final EosNative.Notification requested = this::onRequest;
    private final EosNative.Notification established = this::onEstablished;
    private final EosNative.Notification closed = this::onClosed;
    private final LinkedHashMap<Pointer, String> idNames = new LinkedHashMap<>();
    private final LinkedHashMap<String, Pointer> idHandles = new LinkedHashMap<>();
    private EosTransport.Listener listener;
    private long requestId, establishedId, closedId;
    private boolean disposed;

    EosP2p(EosPlatform platform) throws IOException {
        api = platform.nativeApi();
        p2p = platform.p2pHandle();
        localUser = platform.localUser();
        if (api == null || p2p == null || localUser == null) {
            close();
            throw new IOException("Sign in to Epic Online Services before opening a P2P connection.");
        }
        socket.setInt(0, 1);
        socket.setString(4, SOCKET_NAME, "US-ASCII");
        send.setInt(0, 3);
        send.setPointer(8, localUser);
        send.setPointer(24, socket);
        send.setPointer(40, data);
        send.setInt(48, 1); // bAllowDelayedDelivery
        send.setInt(52, 2); // EOS_PR_ReliableOrdered
        receive.setInt(0, 2);
        receive.setPointer(8, localUser);
        receive.setInt(16, EosStreamFrame.PACKET_BYTES);
        receive.setPointer(24, channel);
    }

    private static Memory memory(long size) {
        var memory = new Memory(size);
        memory.clear();
        return memory;
    }

    @Override public void register(EosTransport.Listener listener) throws IOException {
        this.listener = listener;
        try (Memory options = memory(24)) {
            options.setInt(0, 1);
            options.setPointer(8, localUser);
            options.setPointer(16, socket);
            requestId = api.longValue(PREFIX + "AddNotifyPeerConnectionRequest", p2p, options, null, requested);
            establishedId = api.longValue(PREFIX + "AddNotifyPeerConnectionEstablished", p2p, options, null, established);
            closedId = api.longValue(PREFIX + "AddNotifyPeerConnectionClosed", p2p, options, null, closed);
        }
        if (requestId == 0 || establishedId == 0 || closedId == 0) {
            throw new IOException("EOS couldn't register EnderLink connection notifications.");
        }
        try (Memory options = memory(24)) {
            options.setInt(0, 1);
            options.setLong(8, 4L * 1024 * 1024);
            options.setLong(16, 2L * 1024 * 1024);
            check(api.number(PREFIX + "SetPacketQueueSize", p2p, options), "set the packet queue size");
        }
    }

    @Override public boolean accept(String peer) throws IOException {
        try (Memory options = peerOptions(peer)) {
            return api.number(PREFIX + "AcceptConnection", p2p, options) == SUCCESS;
        }
    }

    @Override public boolean send(String peer, byte channel, byte[] bytes, boolean autoConnect) throws IOException {
        send.setPointer(16, peerId(peer));
        send.setByte(32, channel);
        send.setInt(36, bytes.length);
        send.setInt(56, autoConnect ? 0 : 1); // bDisableAutoAcceptConnection
        data.write(0, bytes, 0, bytes.length);
        int result = api.number(PREFIX + "SendPacket", p2p, send);
        if (result == LIMIT_EXCEEDED || result == NO_CONNECTION) return false;
        check(result, "send a packet");
        return true;
    }

    @Override public EosTransport.Packet receive(byte expectedChannel) throws IOException {
        channel.setByte(0, expectedChannel);
        senderSocket.setInt(0, 1);
        int result = api.number(PREFIX + "ReceivePacket", p2p, receive, sender, senderSocket,
                receivedChannel, data, length);
        if (result == NOT_FOUND) return null;
        check(result, "receive a packet");
        int bytes = length.getInt(0);
        String peer = peerName(sender.getPointer(0));
        if (peer == null || !socketMatches(senderSocket) || receivedChannel.getByte(0) != expectedChannel
                || bytes <= 0 || bytes > EosStreamFrame.PACKET_BYTES) return new EosTransport.Packet("", new byte[0]);
        return new EosTransport.Packet(peer, data.getByteArray(0, bytes));
    }

    private void onRequest(Pointer info) {
        try {
            if (disposed || !socketMatches(info.getPointer(24))) return;
            String peer = peerName(info.getPointer(16));
            if (peer != null && listener.requested(peer) && !accept(peer)) {
                listener.closed(peer, NO_CONNECTION);
            }
        } catch (IOException | RuntimeException error) {
            LOG.warn("Could not accept an EOS peer request", error);
        }
    }

    private void onEstablished(Pointer info) {
        if (disposed || !socketMatches(info.getPointer(24))) return;
        String peer = peerName(info.getPointer(16));
        if (peer == null) return;
        PeerTransport.Route route = switch (info.getInt(36)) {
            case 1 -> PeerTransport.Route.DIRECT;
            case 2 -> PeerTransport.Route.RELAY;
            default -> PeerTransport.Route.UNKNOWN;
        };
        listener.route(peer, route);
    }

    private void onClosed(Pointer info) {
        if (disposed || !socketMatches(info.getPointer(24))) return;
        String peer = peerName(info.getPointer(16));
        if (peer != null) listener.closed(peer, info.getInt(32));
    }

    private static boolean socketMatches(Pointer socket) {
        if (socket == null) return false;
        // The SDK guarantees that the socket structure contains a NUL-terminated name.
        return SOCKET_NAME.equals(socket.getString(4, "US-ASCII"));
    }

    private Pointer peerId(String peer) throws IOException {
        Pointer known = idHandles.get(peer);
        if (known != null) return known;
        Pointer parsed;
        try {
            parsed = api.productUser(peer);
        } catch (IllegalArgumentException error) {
            throw new IOException("The other player's EOS ID is invalid.", error);
        }
        if (parsed == null) throw new IOException("The other player's EOS ID is invalid.");
        cache(parsed, peer);
        return parsed;
    }

    private String peerName(Pointer pointer) {
        if (pointer == null) return null;
        String name = idNames.get(pointer);
        if (name == null) {
            name = api.productUser(pointer);
            if (name != null && !name.isEmpty()) {
                name = PeerIdentity.epic(name).id();
                cache(pointer, name);
            }
        }
        return name;
    }

    private void cache(Pointer pointer, String name) {
        if (!idNames.containsKey(pointer) && idNames.size() >= PUID_CACHE_LIMIT) {
            String removed = idNames.pollFirstEntry().getValue();
            idHandles.remove(removed);
        }
        idNames.put(pointer, name);
        idHandles.put(name, pointer);
    }

    @Override public EosTransport.PacketQueue queueInfo() throws IOException {
        try (Memory options = memory(4); Memory result = memory(48)) {
            options.setInt(0, 1);
            check(api.number(PREFIX + "GetPacketQueueInfo", p2p, options, result), "read packet queue statistics");
            return new EosTransport.PacketQueue(result.getLong(8), result.getLong(16),
                    result.getLong(32), result.getLong(40));
        }
    }

    @Override public void relayPolicy(EosTransport.RelayPolicy policy) throws IOException {
        try (Memory options = memory(8)) {
            options.setInt(0, 1);
            options.setInt(4, switch (policy) {
                case DIRECT_ONLY -> 0;
                case ALLOW_RELAY -> 1;
                case FORCE_RELAY -> 2;
            });
            check(api.number(PREFIX + "SetRelayControl", p2p, options), "set the relay policy");
        }
    }

    @Override public void close(String peer) {
        if (disposed) return;
        try (Memory options = peerOptions(peer)) {
            api.number(PREFIX + "CloseConnection", p2p, options);
        } catch (IOException error) {
            LOG.debug("Could not close an EOS peer connection", error);
        }
    }

    private Memory peerOptions(String peer) throws IOException {
        Pointer remote = peerId(peer);
        Memory options = memory(32);
        options.setInt(0, 1);
        options.setPointer(8, localUser);
        options.setPointer(16, remote);
        options.setPointer(24, socket);
        return options;
    }

    private static void check(int result, String action) throws IOException {
        if (result != SUCCESS) throw new IOException("EOS couldn't " + action + " (code " + result + ").");
    }

    @Override public void close() {
        if (disposed) return;
        disposed = true;
        try {
            if (requestId != 0) api.call(PREFIX + "RemoveNotifyPeerConnectionRequest", p2p, requestId);
            if (establishedId != 0) api.call(PREFIX + "RemoveNotifyPeerConnectionEstablished", p2p, establishedId);
            if (closedId != 0) api.call(PREFIX + "RemoveNotifyPeerConnectionClosed", p2p, closedId);
        } finally {
            for (Memory memory : new Memory[]{socket, send, receive, channel, sender, senderSocket,
                    receivedChannel, length, data}) memory.close();
        }
    }
}
