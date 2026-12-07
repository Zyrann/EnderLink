package dev.enderlink.steam;

import dev.enderlink.world.JoinProtection;
import org.junit.jupiter.api.Test;

import java.nio.ByteBuffer;

import static org.junit.jupiter.api.Assertions.*;

class SteamAdmissionHelloTest {
    @Test
    void passwordFreeClientCanStillJoinAPhaseTwoHost() {
        byte[] legacy = {0x45, 0x4c, 0x4b, 1, 1, 2, 3, 4, 5, 6, 7, 8};
        var hello = new SteamService.Hello(0x0102030405060708L, "");
        assertArrayEquals(legacy, hello.encode());
        assertEquals(hello, SteamService.Hello.decode(legacy));
    }

    @Test
    void unicodePasswordSurvivesWireEncodingAtTheLimit() {
        var hello = new SteamService.Hello(17, "雨".repeat(JoinProtection.MAX_PASSWORD_LENGTH));
        assertEquals(hello, SteamService.Hello.decode(hello.encode()));
    }

    @Test
    void malformedOrOversizedPasswordHelloIsRejected() {
        byte[] invalidUtf8 = ByteBuffer.allocate(14).putInt(0x454c4b02).putLong(17).put((byte) 0xc3).put((byte) 0x28).array();
        assertNull(SteamService.Hello.decode(invalidUtf8));
        byte[] tooLong = ByteBuffer.allocate(77).putInt(0x454c4b02).putLong(17).put("x".repeat(65).getBytes()).array();
        assertNull(SteamService.Hello.decode(tooLong));
        assertThrows(IllegalArgumentException.class, () -> new SteamService.Hello(17, "x".repeat(65)).encode());
    }
}
