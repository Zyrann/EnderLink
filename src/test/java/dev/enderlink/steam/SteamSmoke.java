package dev.enderlink.steam;

import com.codedisaster.steamworks.SteamAPI;
import com.sun.jna.Pointer;
import com.sun.jna.ptr.IntByReference;

import java.util.Arrays;
import java.util.concurrent.TimeUnit;

import static dev.enderlink.steam.SteamNative.*;

/** Explicit runtime probe. No Steam account or client is required to check native loading. */
public final class SteamSmoke {
    private SteamSmoke() {}

    public static void main(String[] args) throws Exception {
        var library = new SteamLibraries().open();
        var api = new SteamNative(library);
        api.verifySymbols();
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
            var transport = new SteamTransport(api, api.accessor("SteamNetworkingUtils_SteamAPI_v004"));
            try {
                transport.listen(stream -> stream.close());
                SteamAPI.runCallbacks();
                System.out.println("Steam P2P listener opened successfully.");
            } finally {
                transport.close();
            }
        } finally {
            SteamAPI.shutdown();
        }
    }

    private static void exchangeNativeMessages(SteamNative api) throws Exception {
        Pointer sockets = api.accessor("SteamNetworkingSockets_SteamAPI_v012");
        var source = new IntByReference();
        var target = new IntByReference();
        if (!api.truth(SOCKETS + "CreateSocketPair", sockets, source, target, (byte) 0, null, null)) {
            throw new IllegalStateException("Steam couldn't create a local socket pair.");
        }
        try {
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
