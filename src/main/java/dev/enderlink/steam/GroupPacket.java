package dev.enderlink.steam;

import java.io.IOException;
import java.nio.ByteBuffer;
import java.nio.charset.StandardCharsets;
import java.util.UUID;

public record GroupPacket(long peer, UUID group, Kind kind, String text, String author) {
    public enum Kind { INVITE, JOIN, LEAVE, CLOSE, MESSAGE, RELAY }

    private static final int MAGIC = 0x454c4701;
    private static final int HEADER = Integer.BYTES + 2 * Long.BYTES + 2;
    public static final int MAX_TITLE = 32;
    public static final int MAX_AUTHOR = 32;
    static final int MAX_PACKET = HEADER + 3 * (MAX_AUTHOR + DirectMessage.MAX_LENGTH);

    public static GroupPacket control(long peer, UUID group, Kind kind) {
        return new GroupPacket(peer, group, kind, "", "");
    }

    byte[] encode() throws IOException {
        if (!valid()) throw new IOException("The group chat message is invalid or too long.");
        byte[] name = author.getBytes(StandardCharsets.UTF_8);
        byte[] body = text.getBytes(StandardCharsets.UTF_8);
        return ByteBuffer.allocate(HEADER + name.length + body.length).putInt(MAGIC)
                .putLong(group.getMostSignificantBits()).putLong(group.getLeastSignificantBits())
                .put((byte) kind.ordinal()).put((byte) name.length).put(name).put(body).array();
    }

    static GroupPacket decode(long peer, byte[] bytes) {
        if (bytes.length < HEADER || bytes.length > MAX_PACKET) return null;
        var buffer = ByteBuffer.wrap(bytes);
        if (buffer.getInt() != MAGIC) return null;
        var group = new UUID(buffer.getLong(), buffer.getLong());
        int kind = Byte.toUnsignedInt(buffer.get());
        int authorBytes = Byte.toUnsignedInt(buffer.get());
        if (kind >= Kind.values().length || authorBytes > buffer.remaining()) return null;
        try {
            String author = StandardCharsets.UTF_8.newDecoder().decode(buffer.slice(buffer.position(), authorBytes)).toString();
            buffer.position(buffer.position() + authorBytes);
            String body = StandardCharsets.UTF_8.newDecoder().decode(buffer).toString();
            var packet = new GroupPacket(peer, group, Kind.values()[kind], body, author);
            return packet.valid() ? packet : null;
        } catch (java.nio.charset.CharacterCodingException error) {
            return null;
        }
    }

    private boolean valid() {
        return switch (kind) {
            case INVITE -> author.isEmpty() && DirectMessage.valid(text, MAX_TITLE);
            case MESSAGE -> author.isEmpty() && DirectMessage.valid(text, DirectMessage.MAX_LENGTH);
            case RELAY -> DirectMessage.valid(author, MAX_AUTHOR) && DirectMessage.valid(text, DirectMessage.MAX_LENGTH);
            case JOIN, LEAVE, CLOSE -> author.isEmpty() && text.isEmpty();
        };
    }
}
