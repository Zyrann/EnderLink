package dev.enderlink.steam;

import com.sun.jna.Memory;
import dev.enderlink.transport.PeerTransport;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.*;

class SteamMetricsTest {
    @Test
    void readsMeasuredRatesAndConvertsSteamDeliveryQualityToEstimatedLoss() {
        try (var status = new Memory(120); var info = new Memory(1024)) {
            status.clear();
            info.clear();
            status.setInt(4, 72);
            status.setFloat(8, 0.80f);
            status.setFloat(12, 0.95f);
            status.setFloat(20, 6144f);
            status.setFloat(28, 2048f);
            status.setInt(36, 111);
            status.setInt(40, 14800);
            status.setInt(44, 222);
            info.setInt(172, 0x64696164);
            info.setInt(440, 16);
            var measured = SteamMetrics.read(status, info);

            assertEquals(72, measured.pingMillis());
            assertEquals(20f, measured.inboundLossPercent(), 0.001f);
            assertEquals(5f, measured.outboundLossPercent(), 0.001f);
            assertEquals(2048f, measured.inboundBytesPerSecond());
            assertEquals(6144f, measured.outboundBytesPerSecond());
            assertEquals(14800, measured.pendingReliableBytes());
            assertEquals(PeerTransport.Route.RELAY, measured.route());
            assertEquals("iadd", measured.relay());
        }
    }

    @Test
    void keepsUnavailableOrInvalidDataDistinctFromZero() {
        try (var status = new Memory(120); var info = new Memory(1024)) {
            status.clear();
            info.clear();
            status.setInt(4, -1);
            status.setFloat(8, -1f);
            status.setFloat(12, Float.NaN);
            status.setFloat(20, Float.POSITIVE_INFINITY);
            status.setInt(40, -7);
            info.setInt(440, 16);
            var measured = SteamMetrics.read(status, info);

            assertEquals(-1, measured.pingMillis());
            assertEquals(-1f, measured.inboundLossPercent());
            assertEquals(-1f, measured.outboundLossPercent());
            assertEquals(-1f, measured.outboundBytesPerSecond());
            assertEquals(-1, measured.pendingReliableBytes());
            assertEquals(PeerTransport.Route.RELAY, measured.route());
            assertEquals("", measured.relay());
            assertEquals(PeerTransport.Route.UNKNOWN, SteamMetrics.read(status, null).route());
        }
    }

    @Test
    void transportsWithoutQueueMetricsLeavePendingBytesUnavailable() {
        var metrics = new PeerTransport.Metrics(25, 0, 0, 0, 0, PeerTransport.Route.DIRECT, "");
        assertEquals(-1, metrics.pendingReliableBytes());
    }

    @Test
    void acceptsOnlyBoundedPrintableRouteDescriptions() {
        assertTrue(SteamMetrics.validLocation("iad=43,fra=92"));
        assertTrue(SteamMetrics.validLocation("a".repeat(1023)));
        assertFalse(SteamMetrics.validLocation("a".repeat(1024)));
        assertFalse(SteamMetrics.validLocation("iad=43\0ignored"));
        assertFalse(SteamMetrics.validLocation("iad=43\nfra=92"));
        assertFalse(SteamMetrics.validLocation(null));
    }
}
