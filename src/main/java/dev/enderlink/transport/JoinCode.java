package dev.enderlink.transport;

import java.nio.ByteBuffer;
import java.util.Base64;

public record JoinCode(long host, long token) {
    public JoinCode {
        if (host == 0 || token == 0) throw new IllegalArgumentException("This EnderLink join code is invalid.");
    }

    public static JoinCode parse(String text) {
        String code = text.strip();
        if (code.length() == 22) {
            try {
                ByteBuffer bytes = ByteBuffer.wrap(Base64.getUrlDecoder().decode(code));
                return new JoinCode(bytes.getLong(), bytes.getLong());
            } catch (IllegalArgumentException ignored) {
                // Report a single message for mistyped codes.
            }
        }
        throw new IllegalArgumentException("This EnderLink join code is invalid. Copy the full code from the host.");
    }

    @Override
    public String toString() {
        return Base64.getUrlEncoder().withoutPadding()
                .encodeToString(ByteBuffer.allocate(16).putLong(host).putLong(token).array());
    }
}
