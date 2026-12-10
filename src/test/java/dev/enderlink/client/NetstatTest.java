package dev.enderlink.client;

import dev.enderlink.transport.PeerTransport;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.*;

class NetstatTest {
    @Test
    void formatsLocalRatesRouteLossAndQueue() {
        var metrics = new PeerTransport.Metrics(47, 2.5f, 0, 2048, 1024, PeerTransport.Route.RELAY, "iad", 3072);
        assertEquals("Friend | Ping 47 ms | Relay iad | Estimated loss in 2.5%, out 0.0% | "
                        + "Rate in 2.0 KiB/s, out 1.0 KiB/s | Pending reliable 3.0 KiB",
                Netstat.describe("Friend", metrics));
    }

    @Test
    void doesNotInterceptOtherWorldCommands() {
        assertTrue(Netstat.matches("enderlink netstat"));
        assertFalse(Netstat.matches("enderlink"));
        assertFalse(Netstat.matches("enderlink audit"));
        assertFalse(Netstat.matches("enderlink vote approve"));
        assertFalse(Netstat.matches("enderlink netstat other"));
    }
}
