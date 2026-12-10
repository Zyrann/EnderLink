package dev.enderlink.client;

import dev.enderlink.transport.PeerTransport;

import java.util.HashMap;
import java.util.HashSet;
import java.util.Map;
import java.util.Set;

final class ConnectionHealth {
    private static final int REQUIRED_SAMPLES = 3;
    private final Map<Long, Streak> streaks = new HashMap<>();

    private record Streak(int count, boolean warned) {}

    Set<Long> sample(Map<Long, PeerTransport.Metrics> metrics) {
        streaks.keySet().retainAll(metrics.keySet());
        var warnings = new HashSet<Long>();
        for (var entry : metrics.entrySet()) {
            long peer = entry.getKey();
            var measured = entry.getValue();
            var previous = streaks.getOrDefault(peer, new Streak(0, false));
            if (poor(measured)) {
                int count = previous.count() > 0 ? Math.min(REQUIRED_SAMPLES, previous.count() + 1) : 1;
                boolean due = count == REQUIRED_SAMPLES && !previous.warned();
                if (due) warnings.add(peer);
                streaks.put(peer, new Streak(count, previous.warned() || due));
            } else if (measured.pingMillis() >= 0 || measured.inboundLossPercent() >= 0 || measured.outboundLossPercent() >= 0) {
                int count = previous.count() < 0 ? Math.max(-REQUIRED_SAMPLES, previous.count() - 1) : -1;
                streaks.put(peer, new Streak(count, previous.warned() && count > -REQUIRED_SAMPLES));
            } else {
                streaks.put(peer, new Streak(0, previous.warned()));
            }
        }
        return warnings;
    }

    static boolean poor(PeerTransport.Metrics measured) {
        return measured.pingMillis() >= 250 || measured.inboundLossPercent() >= 10 || measured.outboundLossPercent() >= 10;
    }
}
