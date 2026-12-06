package dev.enderlink.steam;

import com.sun.jna.Callback;
import com.sun.jna.Function;
import com.sun.jna.Memory;
import com.sun.jna.NativeLibrary;
import com.sun.jna.Pointer;

import java.util.HashMap;
import java.util.Map;

/** Bindings to the Steamworks SDK 1.62 flat API shipped by steamworks4j 1.10.0. */
public final class SteamNative {
    static final String SOCKETS = "ISteamNetworkingSockets_";
    static final String MESSAGES = "ISteamNetworkingMessages_";
    static final String UTILS = "ISteamNetworkingUtils_";
    static final int RELIABLE_NO_NAGLE = 9;
    static final int OK = 1;
    // These prefixes are identical in the SDK's 64-bit Windows, Linux and macOS layouts.
    static final int IDENTITY_BYTES = 136;
    static final int LISTEN_SOCKET_OFFSET = 144;
    static final int RELAY_POP_OFFSET = 172;
    static final int CONNECTION_STATE_OFFSET = 176;
    static final int CONNECTION_END_REASON_OFFSET = 180;
    static final int MESSAGE_IDENTITY_OFFSET = 16;

    public interface Notification extends Callback {
        void invoke(Pointer event);
    }

    private final NativeLibrary library;
    private final Map<String, Function> functions = new HashMap<>();

    public SteamNative(NativeLibrary library) {
        this.library = library;
    }

    Function function(String symbol) {
        return functions.computeIfAbsent(symbol, name -> library.getFunction("SteamAPI_" + name));
    }

    public void verifySymbols() {
        for (String symbol : new String[] {
                "SteamNetworkingSockets_SteamAPI_v012", "SteamNetworkingUtils_SteamAPI_v004",
                "SteamNetworkingMessages_SteamAPI_v002", "SteamUtils_v010", "SteamUser_v023",
                "ISteamUtils_GetAppID", "ISteamUser_BLoggedOn",
                SOCKETS + "CreateListenSocketP2P", SOCKETS + "ConnectP2P", SOCKETS + "AcceptConnection",
                SOCKETS + "CloseConnection", SOCKETS + "CloseListenSocket", SOCKETS + "GetConnectionInfo",
                SOCKETS + "SendMessageToConnection", SOCKETS + "ReceiveMessagesOnConnection", SOCKETS + "RunCallbacks",
                MESSAGES + "SendMessageToUser", MESSAGES + "ReceiveMessagesOnChannel",
                MESSAGES + "AcceptSessionWithUser", MESSAGES + "CloseSessionWithUser",
                UTILS + "InitRelayNetworkAccess", UTILS + "GetRelayNetworkStatus", UTILS + "SetGlobalCallback_MessagesSessionRequest",
                "SteamNetworkingIdentity_SetSteamID64", "SteamNetworkingIdentity_GetSteamID64",
                "SteamNetworkingMessage_t_Release", "SteamNetworkingConfigValue_t_SetInt32",
                "SteamNetworkingConfigValue_t_SetPtr"
        }) function(symbol);
    }

    Pointer accessor(String name) {
        Pointer pointer = function(name).invokePointer(new Object[0]);
        if (pointer == null) throw new IllegalStateException("Steam did not provide " + name + ".");
        return pointer;
    }

    int number(String name, Object... args) {
        return function(name).invokeInt(args);
    }

    boolean truth(String name, Object... args) {
        // The flat API returns C++ bool, so only the low byte is defined.
        return (number(name, args) & 0xff) != 0;
    }

    void call(String name, Object... args) {
        function(name).invokeVoid(args);
    }

    Memory identity(long steamId) {
        Memory identity = new Memory(IDENTITY_BYTES);
        identity.clear();
        call("SteamNetworkingIdentity_SetSteamID64", identity, steamId);
        return identity;
    }

    long steamId(Pointer identity) {
        return function("SteamNetworkingIdentity_GetSteamID64").invokeLong(new Object[] {identity});
    }
}
