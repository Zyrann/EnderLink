package dev.enderlink.transport;

import java.nio.charset.StandardCharsets;
import java.util.Locale;
import java.util.UUID;

/** Authenticated account on one networking backend. */
public record PeerIdentity(Backend backend, String id) {
    public enum Backend { STEAM, EPIC }

    public PeerIdentity {
        if (backend == Backend.STEAM) {
            long number = Long.parseUnsignedLong(id);
            if (number == 0 || !Long.toUnsignedString(number).equals(id)) {
                throw new IllegalArgumentException("Invalid Steam ID.");
            }
        } else if (backend == Backend.EPIC && id != null && id.matches("[0-9a-fA-F]{32}")) {
            id = id.toLowerCase(Locale.ROOT);
        } else {
            throw new IllegalArgumentException("Invalid Epic Product User ID.");
        }
    }

    public static PeerIdentity steam(long id) { return new PeerIdentity(Backend.STEAM, Long.toUnsignedString(id)); }
    public static PeerIdentity epic(String id) { return new PeerIdentity(Backend.EPIC, id); }
    public long steamId() { return backend == Backend.STEAM ? Long.parseUnsignedLong(id) : 0; }
    public String saveKey() { return backend == Backend.STEAM ? id : "EPIC:" + id; }
    public static PeerIdentity fromSaveKey(String key) {
        return key.startsWith("EPIC:") ? epic(key.substring(5)) : new PeerIdentity(Backend.STEAM, key);
    }
    public UUID uuid() {
        return UUID.nameUUIDFromBytes(("EnderLink:" + (backend == Backend.STEAM ? "Steam:" : "Epic:") + id)
                .getBytes(StandardCharsets.UTF_8));
    }
}
