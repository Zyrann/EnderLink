package dev.enderlink.transport;

import java.util.Locale;

public record JoinCode(PeerIdentity peer, PeerIdentity alternate) {
    public JoinCode(PeerIdentity peer) { this(peer, null); }

    public static JoinCode parse(String input) {
        String value = input.strip();
        if (value.length() > 64) throw invalid();
        int separator = value.indexOf(':');
        if (separator < 0) throw invalid();
        try {
            if (value.regionMatches(true, 0, "AUTO:", 0, 5)) {
                String[] parts = value.split(":", -1);
                if (parts.length != 3) throw invalid();
                return new JoinCode(new PeerIdentity(PeerIdentity.Backend.STEAM, parts[1]), PeerIdentity.epic(parts[2]));
            }
            var backend = PeerIdentity.Backend.valueOf(value.substring(0, separator).toUpperCase(Locale.ROOT));
            return new JoinCode(new PeerIdentity(backend, value.substring(separator + 1)));
        } catch (IllegalArgumentException e) {
            throw invalid();
        }
    }

    private static IllegalArgumentException invalid() {
        return new IllegalArgumentException("Enter a valid AUTO:, STEAM:, or EPIC: EnderLink join code.");
    }

    @Override public String toString() {
        return alternate == null ? peer.backend() + ":" + peer.id() : "AUTO:" + peer.id() + ":" + alternate.id();
    }
}
