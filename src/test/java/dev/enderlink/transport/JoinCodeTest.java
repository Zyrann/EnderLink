package dev.enderlink.transport;

import dev.enderlink.world.WorldIdentities;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.nio.file.Path;

import static org.junit.jupiter.api.Assertions.*;

final class JoinCodeTest {
    @Test void parsesAndNormalizesBackend() {
        assertEquals(76561198000000000L, JoinCode.parse(" steam:76561198000000000 ").peer().steamId());
        String epic = "ABCDEF0123456789ABCDEF0123456789";
        assertEquals("EPIC:abcdef0123456789abcdef0123456789", JoinCode.parse("epic:" + epic).toString());
        assertEquals("AUTO:123:abcdef0123456789abcdef0123456789",
                JoinCode.parse("auto:123:" + epic).toString());
        assertThrows(IllegalArgumentException.class, () -> JoinCode.parse("STEAM:0"));
        assertThrows(IllegalArgumentException.class, () -> JoinCode.parse("EPIC:friend:abc"));
    }

    @Test void epicIdentityPersistsAlongsideExistingSteamIdentity(@TempDir Path world) throws Exception {
        var identities = WorldIdentities.open(world);
        var steam = identities.claim(123, "SteamFriend", null);
        var peer = PeerIdentity.epic("abcdef0123456789abcdef0123456789");
        var epic = identities.claim(peer, "EpicFriend", null);
        var reopened = WorldIdentities.open(world);
        assertEquals(steam, reopened.find(123));
        assertEquals(epic, reopened.find(peer));
        assertNotEquals(steam.uuid(), epic.uuid());
        assertThrows(IllegalArgumentException.class, () -> reopened.claim(
                PeerIdentity.epic("0123456789abcdef0123456789abcdef"), "steamfriend", null));
    }
}
