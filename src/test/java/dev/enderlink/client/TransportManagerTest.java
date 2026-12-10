package dev.enderlink.client;

import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertEquals;

final class TransportManagerTest {
    @Test void choosesTheLowerMeasuredRoundTrip() {
        assertEquals(1, TransportManager.chooseRoute(true, 207, true, 71));
        assertEquals(0, TransportManager.chooseRoute(true, 71, true, 207));
        assertEquals(0, TransportManager.chooseRoute(true, 71, true, 71));
    }

    @Test void usesTheReachableRouteAndPreservesSteamWhenMeasurementsAreMissing() {
        assertEquals(1, TransportManager.chooseRoute(false, -1, true, -1));
        assertEquals(0, TransportManager.chooseRoute(true, 207, false, -1));
        assertEquals(0, TransportManager.chooseRoute(true, 207, true, -1));
        assertEquals(-1, TransportManager.chooseRoute(false, -1, false, -1));
    }
}
