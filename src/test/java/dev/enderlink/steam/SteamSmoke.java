package dev.enderlink.steam;

import com.codedisaster.steamworks.SteamAPI;
import com.sun.jna.Memory;
import com.sun.jna.Pointer;
import com.sun.jna.ptr.IntByReference;

import java.net.DatagramSocket;
import java.net.InetAddress;
import java.util.Arrays;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;

import static dev.enderlink.steam.SteamNative.*;

/** Explicit runtime probe. No Steam account or client is required to check native loading. */
public final class SteamSmoke {
    private SteamSmoke() {}

    public static void main(String[] args) throws Exception {
        var library = new SteamLibraries().open();
        var api = new SteamNative(library);
        api.verifySymbols();
        api.function(SOCKETS + "GetConnectionRealTimeStatus");
        api.function(UTILS + "GetLocalPingLocation");
        api.function(UTILS + "ConvertPingLocationToString");
        api.function(UTILS + "ParsePingLocationString");
        api.function(UTILS + "EstimatePingTimeBetweenTwoLocations");
        SteamAPI.releaseCurrentThreadMemory();
        System.out.println("Steam JNI loaded and required flat API symbols resolved on "
                + System.getProperty("os.name") + " " + System.getProperty("os.arch") + ".");
        int id = SteamAppId.configured();
        if (!SteamBootstrap.initialize(id)) {
            System.out.println("Steam initialization unavailable. Start Steam and sign in to test AppID "
                    + Integer.toUnsignedString(id) + ".");
            return;
        }
        try {
            int attached = api.number("ISteamUtils_GetAppID", api.accessor("SteamUtils_v010"));
            if (attached != id) throw new IllegalStateException("Steam initialized with the wrong AppID.");
            boolean online = api.truth("ISteamUser_BLoggedOn", api.accessor("SteamUser_v023"));
            System.out.println("Steam initialized for AppID " + Integer.toUnsignedString(id) + ". Online: " + online);
            exchangeNativeMessages(api);
            Pointer utils = api.accessor("SteamNetworkingUtils_SteamAPI_v004");
            var transport = new SteamTransport(api, utils);
            try {
                checkIncomingListenerCallback(api, transport);
                if (!Arrays.asList(args).contains("--local-only")) {
                    api.call(UTILS + "InitRelayNetworkAccess", utils);
                    transport.listen(stream -> stream.close());
                    SteamAPI.runCallbacks();
                    System.out.println("Steam P2P listener opened successfully.");
                }
            } finally {
                transport.close();
            }
        } finally {
            SteamAPI.shutdown();
        }
    }

    private static void checkIncomingListenerCallback(SteamNative api, SteamTransport transport) throws Exception {
        Pointer sockets = api.accessor("SteamNetworkingSockets_SteamAPI_v012");
        int port;
        try (var reservation = new DatagramSocket(0, InetAddress.getByName("127.0.0.1"))) {
            port = reservation.getLocalPort();
        }
        var inbound = new AtomicInteger();
        try (Memory address = new Memory(18); Memory options = new Memory(16); Memory info = new Memory(1024)) {
            SteamNative.Notification callback = event -> {
                int handle = event.getInt(0);
                if (api.truth(SOCKETS + "GetConnectionInfo", sockets, handle, info)
                        && info.getInt(CONNECTION_STATE_OFFSET) == 1) inbound.compareAndSet(0, handle);
            };
            api.call("SteamNetworkingIPAddr_SetIPv4", address, 0x7f000001, (short) port);
            api.call("SteamNetworkingConfigValue_t_SetPtr", options, 201, callback);
            int listener = api.number(SOCKETS + "CreateListenSocketIP", sockets, address, 1, options);
            if (listener == 0) throw new IllegalStateException("Steam couldn't open the localhost callback test listener.");
            int outbound = 0;
            try {
                outbound = api.number(SOCKETS + "ConnectByIPAddress", sockets, address, 0, null);
                if (outbound == 0) throw new IllegalStateException("Steam couldn't start the localhost callback test.");
                long deadline = System.nanoTime() + TimeUnit.SECONDS.toNanos(4);
                while (inbound.get() == 0 && System.nanoTime() - deadline < 0) {
                    SteamAPI.runCallbacks();
                    transport.poll();
                    Thread.sleep(5);
                }
                if (inbound.get() == 0) throw new IllegalStateException("Steam didn't dispatch the incoming listen callback.");
                if (api.number(SOCKETS + "AcceptConnection", sockets, inbound.get()) != OK) {
                    throw new IllegalStateException("Steam couldn't accept the localhost test connection.");
                }
                deadline = System.nanoTime() + TimeUnit.SECONDS.toNanos(4);
                while (System.nanoTime() - deadline < 0) {
                    SteamAPI.runCallbacks();
                    transport.poll();
                    if (api.truth(SOCKETS + "GetConnectionInfo", sockets, outbound, info)
                            && info.getInt(CONNECTION_STATE_OFFSET) == 3) {
                        System.out.println("The transport poll dispatched Steam's listener callback and localhost reached Connected.");
                        return;
                    }
                    Thread.sleep(5);
                }
                throw new IllegalStateException("The Steam localhost test did not finish connecting.");
            } finally {
                if (outbound != 0) api.truth(SOCKETS + "CloseConnection", sockets, outbound, 0, null, (byte) 0);
                if (inbound.get() != 0) api.truth(SOCKETS + "CloseConnection", sockets, inbound.get(), 0, null, (byte) 0);
                api.truth(SOCKETS + "CloseListenSocket", sockets, listener);
                java.lang.ref.Reference.reachabilityFence(callback);
            }
        }
    }

    private static void exchangeNativeMessages(SteamNative api) throws Exception {
        Pointer sockets = api.accessor("SteamNetworkingSockets_SteamAPI_v012");
        var source = new IntByReference();
        var target = new IntByReference();
        if (!api.truth(SOCKETS + "CreateSocketPair", sockets, source, target, (byte) 0, null, null)) {
            throw new IllegalStateException("Steam couldn't create a local socket pair.");
        }
        try (var realTime = new Memory(SteamMetrics.REALTIME_STATUS_BYTES)) {
            if (api.number(SOCKETS + "GetConnectionRealTimeStatus", sockets, source.getValue(), realTime, 0, null) != OK
                    || realTime.getInt(0) != 3) {
                throw new IllegalStateException("Steam couldn't report current measurements for the local socket pair.");
            }
            byte[] expected = {'E', 'L', 1};
            if (api.number(SOCKETS + "SendMessageToConnection", sockets, source.getValue(), expected,
                    expected.length, RELIABLE_NO_NAGLE, null) != OK) {
                throw new IllegalStateException("Steam couldn't send a reliable local message.");
            }
            Pointer[] received = new Pointer[1];
            long deadline = System.nanoTime() + TimeUnit.SECONDS.toNanos(3);
            while (System.nanoTime() - deadline < 0) {
                if (api.number(SOCKETS + "ReceiveMessagesOnConnection", sockets, target.getValue(), received, 1) == 1) {
                    Pointer message = received[0];
                    try {
                        if (message.getInt(8) != expected.length
                                || !Arrays.equals(expected, message.getPointer(0).getByteArray(0, expected.length))) {
                            throw new IllegalStateException("Steam's native message had unexpected bytes.");
                        }
                    } finally {
                        api.call("SteamNetworkingMessage_t_Release", message);
                    }
                    System.out.println("Steam's native socket pair sent and received reliable data.");
                    return;
                }
                Thread.sleep(5);
            }
            throw new IllegalStateException("Steam's local socket pair timed out.");
        } finally {
            api.truth(SOCKETS + "CloseConnection", sockets, source.getValue(), 0, null, (byte) 0);
            api.truth(SOCKETS + "CloseConnection", sockets, target.getValue(), 0, null, (byte) 0);
        }
    }
}
