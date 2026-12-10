package dev.enderlink.client;

import dev.enderlink.transport.PeerTransport;
import org.junit.jupiter.api.Test;

import java.util.Map;
import java.util.Set;

import static org.junit.jupiter.api.Assertions.assertEquals;

class ConnectionHealthTest {
    @Test
    void warnsOnlyAfterSustainedPoorSamplesAndRearmsAfterRecovery() {
        var health = new ConnectionHealth();
        var poor = Map.of(4L, metrics(285, 0, 0), 8L, metrics(50, 0, 12));
        var good = Map.of(4L, metrics(90, 0, 0), 8L, metrics(90, 0, 0));
        assertEquals(Set.of(), health.sample(poor));
        assertEquals(Set.of(), health.sample(poor));
        assertEquals(Set.of(4L, 8L), health.sample(poor));
        assertEquals(Set.of(), health.sample(poor));
        assertEquals(Set.of(), health.sample(good));
        assertEquals(Set.of(), health.sample(good));
        assertEquals(Set.of(), health.sample(good));
        assertEquals(Set.of(), health.sample(poor));
        assertEquals(Set.of(), health.sample(poor));
        assertEquals(Set.of(4L, 8L), health.sample(poor));
    }

    @Test
    void missingMeasurementsAndDisconnectsDoNotAccumulateWarnings() {
        var health = new ConnectionHealth();
        var poor = Map.of(1L, metrics(285, 0, 0));
        var unknown = Map.of(1L, metrics(-1, -1, -1));
        assertEquals(Set.of(), health.sample(poor));
        assertEquals(Set.of(), health.sample(unknown));
        assertEquals(Set.of(), health.sample(poor));
        assertEquals(Set.of(), health.sample(Map.of()));
        assertEquals(Set.of(), health.sample(poor));
        assertEquals(Set.of(), health.sample(poor));
        assertEquals(Set.of(1L), health.sample(poor));
    }

    private static PeerTransport.Metrics metrics(int ping, float inbound, float outbound) {
        return new PeerTransport.Metrics(ping, inbound, outbound, 0, 0, PeerTransport.Route.DIRECT, "");
    }
}
