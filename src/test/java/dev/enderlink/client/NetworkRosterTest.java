package dev.enderlink.client;

import dev.enderlink.transport.PeerTransport;
import org.junit.jupiter.api.Test;

import java.util.List;
import java.util.UUID;

import static org.junit.jupiter.api.Assertions.*;

class NetworkRosterTest {
    @Test
    void roundTripsHostObservedPlayerMetricsWithoutExposingNetworkEndpoints() {
        var sample = new NetworkRoster.PlayerLink(UUID.randomUUID(),
                new PeerTransport.Metrics(45, 1.75f, 0, 32768, 256, PeerTransport.Route.RELAY, "iad"));
        assertEquals(List.of(sample), NetworkRoster.decode(NetworkRoster.encode(List.of(sample))));
        assertFalse(NetworkRoster.encode(List.of(sample)).contains(":"));
    }

    @Test
    void ignoresMalformedRowsAndInvalidMeasurements() {
        var player = UUID.randomUUID();
        String malformed = player + "\t-10\t0\t0\t0\t0\tRELAY\tiad\n"
                + player + "\t1\tNaN\t0\t0\t0\tRELAY\tiad\n"
                + player + "\t1\t0\t0\t0\t0\tRELAY\t1.2.3.4\n";
        assertEquals(List.of(), NetworkRoster.decode(malformed));
    }
}
