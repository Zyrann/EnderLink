package dev.enderlink.eos;

import dev.enderlink.transport.PeerTransport;

import java.io.IOException;
import java.nio.ByteBuffer;
import java.util.Arrays;

record EosStreamFrame(int kind, long session, int totalLength, int offset, byte[] payload) {
    static final int PACKET_BYTES = 1170; // EOS_P2P_MAX_PACKET_SIZE (Windows SDK 1.20.1.2)
    private static final int MAGIC = 0x454c4531;
    private static final int HEADER = Integer.BYTES + 1 + Long.BYTES + 2 * Integer.BYTES;
    static final int FRAGMENT_BYTES = PACKET_BYTES - HEADER;
    static final int OPEN = 1, ACCEPT = 2, DATA = 3, PING = 4, PONG = 5;

    static byte[] control(int kind, long session) { return control(kind, session, 0); }

    static byte[] control(int kind, long session, int sequence) {
        return header(kind, session, sequence, 0, 0).array();
    }

    static byte[] fragment(long session, byte[] chunk, int offset) {
        int length = Math.min(FRAGMENT_BYTES, chunk.length - offset);
        return header(DATA, session, chunk.length, offset, length).put(chunk, offset, length).array();
    }

    private static ByteBuffer header(int kind, long session, int length, int offset, int payloadLength) {
        return ByteBuffer.allocate(HEADER + payloadLength).putInt(MAGIC).put((byte) kind)
                .putLong(session).putInt(length).putInt(offset);
    }

    static EosStreamFrame read(byte[] packet) throws IOException {
        if (packet.length < HEADER || packet.length > PACKET_BYTES) throw invalid();
        ByteBuffer fields = ByteBuffer.wrap(packet);
        if (fields.getInt() != MAGIC) throw invalid();
        int kind = Byte.toUnsignedInt(fields.get());
        long session = fields.getLong();
        int length = fields.getInt();
        int offset = fields.getInt();
        if (session == 0) throw invalid();
        if (kind == DATA) {
            if (length < 1 || length > PeerTransport.MAX_CHUNK_BYTES || offset < 0 || offset >= length
                    || offset % FRAGMENT_BYTES != 0 || fields.remaining() != Math.min(FRAGMENT_BYTES, length - offset)) {
                throw invalid();
            }
        } else if (kind < OPEN || kind > PONG || offset != 0 || fields.hasRemaining()
                || ((kind == OPEN || kind == ACCEPT) && length != 0)) {
            throw invalid();
        }
        return new EosStreamFrame(kind, session, length, offset, Arrays.copyOfRange(packet, HEADER, packet.length));
    }

    static IOException invalid() { return new IOException("Your friend sent an invalid EnderLink EOS packet."); }
}
