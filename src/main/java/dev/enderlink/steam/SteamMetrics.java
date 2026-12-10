package dev.enderlink.steam;

import com.sun.jna.Pointer;
import dev.enderlink.transport.PeerTransport;

import java.util.Locale;

final class SteamMetrics {
    // SteamNetConnectionRealTimeStatus_t and SteamNetConnectionInfo_t, SDK 1.62 on Windows x64.
    static final int REALTIME_STATUS_BYTES = 120;
    static final int LOCATION_BYTES = 512;
    static final int LOCATION_STRING_BYTES = 1024;
    private static final int PENDING_RELIABLE_OFFSET = 40;
    private static final int FLAGS_OFFSET = 440;
    private static final int FLAG_RELAYED = 16;

    private SteamMetrics() {}

    static PeerTransport.Metrics read(Pointer status, Pointer connectionInfo) {
        int ping = Math.max(-1, status.getInt(4));
        float inboundLoss = estimatedLoss(status.getFloat(8));
        float outboundLoss = estimatedLoss(status.getFloat(12));
        float outboundBytes = rate(status.getFloat(20));
        float inboundBytes = rate(status.getFloat(28));
        int pendingReliable = Math.max(-1, status.getInt(PENDING_RELIABLE_OFFSET));
        int pop = connectionInfo == null ? 0 : connectionInfo.getInt(SteamNative.RELAY_POP_OFFSET);
        var route = connectionInfo == null ? PeerTransport.Route.UNKNOWN
                : pop != 0 || (connectionInfo.getInt(FLAGS_OFFSET) & FLAG_RELAYED) != 0
                ? PeerTransport.Route.RELAY : PeerTransport.Route.DIRECT;
        return new PeerTransport.Metrics(ping, inboundLoss, outboundLoss, inboundBytes, outboundBytes, route,
                relayName(pop), pendingReliable);
    }

    static boolean validLocation(String location) {
        return location != null && !location.isEmpty() && location.length() < LOCATION_STRING_BYTES
                && location.chars().allMatch(c -> c >= 0x20 && c <= 0x7e);
    }

    private static float estimatedLoss(float quality) {
        // Steam quality includes packets that did not arrive in order. This is an estimate, not a count.
        return Float.isFinite(quality) && quality >= 0 && quality <= 1 ? (1f - quality) * 100f : -1;
    }

    private static float rate(float bytesPerSecond) {
        return Float.isFinite(bytesPerSecond) && bytesPerSecond >= 0 ? bytesPerSecond : -1;
    }

    private static String relayName(int pop) {
        if (pop == 0) return "";
        // This is Valve's POP identifier encoding. The optional fourth byte is in the high bits.
        var result = new StringBuilder(4);
        for (int shift : new int[]{16, 8, 0, 24}) {
            char c = (char) ((pop >>> shift) & 0xff);
            if (c == 0) break;
            if (!(c >= 'a' && c <= 'z' || c >= 'A' && c <= 'Z' || c >= '0' && c <= '9')) return "";
            result.append(c);
        }
        return result.toString().toLowerCase(Locale.ROOT);
    }
}
