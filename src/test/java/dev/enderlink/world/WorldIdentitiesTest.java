package dev.enderlink.world;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.UUID;

import static org.junit.jupiter.api.Assertions.*;

class WorldIdentitiesTest {
    @Test
    void derivesGuestUuidFromUnsignedSteamId(@TempDir Path world) throws IOException {
        var identity = WorldIdentities.open(world).claim(-1L, "Guest_1", null);

        assertEquals(UUID.fromString("d36ec2cb-c815-3ef8-ad84-92389b9d7b3a"), identity.uuid());
        assertEquals(identity, WorldIdentities.open(world).find(-1L));
    }

    @Test
    void preservesHostUuidAndNameOnLaterClaims(@TempDir Path world) throws IOException {
        var hostUuid = UUID.fromString("a487d98e-cc97-4b81-b9b7-5db6da751754");
        var host = WorldIdentities.open(world).claim(1L, "LocalHost", hostUuid);

        assertEquals(hostUuid, host.uuid());
        var reopened = WorldIdentities.open(world);
        assertEquals(host, reopened.claim(1L, "OtherName", null));
        assertEquals(host, reopened.claim(1L, "OtherName", WorldIdentities.steamUuid(1L)));
    }

    @Test
    void restoresPreviouslyRenamedIdentityWithoutChangingUuid(@TempDir Path world) throws IOException {
        var identities = WorldIdentities.open(world);
        var original = identities.claim(123L, "FirstName", null);
        var store = world.resolve("enderlink/identities.tsv");
        Files.writeString(store, Files.readString(store).replace("\tFirstName", "\tNew_Name"));

        var reopened = WorldIdentities.open(world);
        var renamed = reopened.find(123L);
        assertEquals(original.uuid(), renamed.uuid());
        assertEquals("New_Name", renamed.name());
        assertEquals(renamed, reopened.claim(123L, "FirstName", null));
        assertEquals("FirstName", reopened.claim(456L, "FirstName", null).name());
    }

    @Test
    void rejectsConflictingNamesAndUuidsWithoutChangingStore(@TempDir Path world) throws IOException {
        var identities = WorldIdentities.open(world);
        var original = identities.claim(1L, "LocalHost", null);
        var guest = identities.claim(2L, "Guest", null);
        var store = world.resolve("enderlink/identities.tsv");
        byte[] saved = Files.readAllBytes(store);

        assertThrows(IllegalArgumentException.class, () -> identities.claim(3L, "localhost", null));
        assertThrows(IllegalArgumentException.class, () -> identities.claim(3L, "OtherName", original.uuid()));
        assertNull(identities.find(3L));
        assertEquals(guest, identities.find(2L));
        assertArrayEquals(saved, Files.readAllBytes(store));
    }

    @Test
    void rejectsInvalidMinecraftNames(@TempDir Path world) throws IOException {
        var identities = WorldIdentities.open(world);
        for (String invalid : new String[] { "Ab", "ABCDEFGHIJKLMNOPQ", "A-b", "A b", "Náme" }) {
            assertThrows(IllegalArgumentException.class, () -> identities.claim(1L, invalid, null), invalid);
        }
        assertNull(identities.find(1L));
        assertEquals("ABC", identities.claim(1L, "ABC", null).name());
        assertEquals("ABCDEFGHIJKLMNOP", identities.claim(2L, "ABCDEFGHIJKLMNOP", null).name());
    }

    @Test
    void keepsIdentitiesIndependentForEachWorld(@TempDir Path root) throws IOException {
        var first = WorldIdentities.open(Files.createDirectory(root.resolve("first")));
        var second = WorldIdentities.open(Files.createDirectory(root.resolve("second")));

        first.claim(1L, "OneWorld", null);
        assertNull(second.find(1L));
        assertEquals("OtherWorld", second.claim(1L, "OtherWorld", null).name());
        assertEquals("OneWorld", first.find(1L).name());
    }

    @Test
    void refusesMalformedStoreWithoutRepairingIt(@TempDir Path world) throws IOException {
        var identities = WorldIdentities.open(world);
        identities.claim(1L, "Guest", null);
        var store = world.resolve("enderlink/identities.tsv");
        String malformed = Files.readString(store) + "2\t43cb28bb-1a36-4458-b30a-fab2f15ca66a\tguest\n";
        Files.writeString(store, malformed);

        assertThrows(IOException.class, () -> WorldIdentities.open(world));
        assertEquals(malformed, Files.readString(store));
    }

    @Test
    void failedWriteLeavesInMemoryIdentityUnchanged(@TempDir Path world) throws IOException {
        var identities = WorldIdentities.open(world);
        var original = identities.claim(1L, "Guest", null);
        var directory = world.resolve("enderlink");
        Files.move(directory, world.resolve("backup"));
        Files.createFile(directory);

        assertThrows(IOException.class, () -> identities.claim(2L, "New_Guest", null));
        assertEquals(original, identities.find(1L));
        assertNull(identities.find(2L));
    }
}
