package dev.enderlink.steam;

import org.junit.jupiter.api.Test;

import java.io.IOException;
import java.util.UUID;

import static org.junit.jupiter.api.Assertions.*;

final class SocialPacketTest {
    @Test
    void roundTripsPrivateMessagesAndRejectsInvalidText() throws IOException {
        assertEquals("Hello 世界", DirectMessage.decode(DirectMessage.encode("  Hello 世界  ")));
        assertThrows(IOException.class, () -> DirectMessage.encode("Hello\nworld"));
        assertThrows(IOException.class, () -> DirectMessage.encode(" "));
        assertThrows(IOException.class, () -> DirectMessage.encode("x".repeat(DirectMessage.MAX_LENGTH + 1)));
        assertNull(DirectMessage.decode(new byte[] {'E', 'L', 'M', 1, (byte) 0xff}));
    }

    @Test
    void groupPacketsKeepAuthenticatedPeerSeparateFromChatAuthor() throws IOException {
        var id = UUID.randomUUID();
        var relay = new GroupPacket(200, id, GroupPacket.Kind.RELAY, "界".repeat(DirectMessage.MAX_LENGTH),
                "友".repeat(GroupPacket.MAX_AUTHOR));
        byte[] bytes = relay.encode();
        var read = GroupPacket.decode(300, bytes);
        assertEquals(300, read.peer());
        assertEquals(id, read.group());
        assertEquals(relay.text(), read.text());
        assertEquals(relay.author(), read.author());
        assertNull(DirectMessage.decode(bytes));
        assertNull(GroupPacket.decode(300, java.util.Arrays.copyOf(bytes, 10)));
    }

    @Test
    void rejectsAuthorsOnMemberPacketsAndTextOnControlPackets() {
        var id = UUID.randomUUID();
        assertThrows(IOException.class, () -> new GroupPacket(1, id, GroupPacket.Kind.MESSAGE, "Hello", "Owner").encode());
        assertThrows(IOException.class, () -> new GroupPacket(1, id, GroupPacket.Kind.JOIN, "Hello", "").encode());
    }
}
