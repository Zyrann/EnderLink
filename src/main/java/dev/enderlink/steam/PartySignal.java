package dev.enderlink.steam;

import java.nio.ByteBuffer;
import java.nio.charset.StandardCharsets;
import java.util.UUID;

public record PartySignal(long peer, UUID id, Kind kind, String detail) {
    public enum Kind { READY_CHECK, READY, NOT_READY, PING_CHECK, PING_LOCATION, HOST_LEAVING,
        PASS_OFFER, PASS_ACCEPT, PASS_DECLINE }

    private static final int MAGIC = 0x454c5034;
    private static final int HEADER = 21;
    static final int MAX_PACKET = HEADER + 1023;

    byte[] encode() {
        if (!validDetail(kind, detail)) throw new IllegalArgumentException("Invalid EnderLink session message.");
        byte[] text = detail.getBytes(StandardCharsets.US_ASCII);
        return ByteBuffer.allocate(HEADER + text.length).putInt(MAGIC).put((byte) kind.ordinal())
                .putLong(id.getMostSignificantBits()).putLong(id.getLeastSignificantBits()).put(text).array();
    }

    static PartySignal decode(long peer, byte[] bytes) {
        if (peer == 0 || bytes.length < HEADER || bytes.length > MAX_PACKET) return null;
        var buffer = ByteBuffer.wrap(bytes);
        if (buffer.getInt() != MAGIC) return null;
        int type = Byte.toUnsignedInt(buffer.get());
        if (type >= Kind.values().length) return null;
        var kind = Kind.values()[type];
        var id = new UUID(buffer.getLong(), buffer.getLong());
        String detail = new String(bytes, HEADER, bytes.length - HEADER, StandardCharsets.US_ASCII);
        return validDetail(kind, detail) ? new PartySignal(peer, id, kind, detail) : null;
    }

    private static boolean validDetail(Kind kind, String detail) {
        if (kind == Kind.PASS_OFFER) return detail.length() == 64
                && detail.chars().allMatch(value -> value >= '0' && value <= '9' || value >= 'a' && value <= 'f');
        return kind == Kind.PING_LOCATION ? detail.length() <= MAX_PACKET - HEADER
                && detail.chars().allMatch(value -> value >= 32 && value <= 126) : detail.isEmpty();
    }
}
