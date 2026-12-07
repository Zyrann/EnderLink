package dev.enderlink.steam;

import java.io.IOException;
import java.nio.ByteBuffer;
import java.nio.charset.CharacterCodingException;
import java.nio.charset.StandardCharsets;

public record DirectMessage(long peer, String text) {
    public static final int MAX_LENGTH = 240;
    private static final int HEADER = 0x454c4d01;
    static final int MAX_PACKET = Integer.BYTES + MAX_LENGTH * 3;

    static byte[] encode(String text) throws IOException {
        if (!valid(text, MAX_LENGTH)) {
            throw new IOException("Enter a single-line message of up to " + MAX_LENGTH + " characters.");
        }
        try {
            var utf8 = StandardCharsets.UTF_8.newEncoder().encode(java.nio.CharBuffer.wrap(text.strip()));
            return ByteBuffer.allocate(Integer.BYTES + utf8.remaining()).putInt(HEADER).put(utf8).array();
        } catch (CharacterCodingException error) {
            throw new IOException("That message contains an unsupported character.", error);
        }
    }

    static String decode(byte[] bytes) {
        if (bytes.length <= Integer.BYTES || bytes.length > MAX_PACKET) return null;
        var packet = ByteBuffer.wrap(bytes);
        if (packet.getInt() != HEADER) return null;
        try {
            String text = StandardCharsets.UTF_8.newDecoder().decode(packet).toString();
            return valid(text, MAX_LENGTH) ? text.strip() : null;
        } catch (CharacterCodingException error) {
            return null;
        }
    }

    public static boolean valid(String text, int maxLength) {
        return !text.isBlank() && text.length() <= maxLength && StandardCharsets.UTF_8.newEncoder().canEncode(text)
                && text.codePoints().noneMatch(character -> Character.isISOControl(character) || character == '§'
                || Character.getType(character) == Character.LINE_SEPARATOR
                || Character.getType(character) == Character.PARAGRAPH_SEPARATOR);
    }
}
