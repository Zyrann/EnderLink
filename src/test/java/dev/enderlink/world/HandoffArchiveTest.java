package dev.enderlink.world;

import net.minecraft.nbt.NbtCompound;
import net.minecraft.nbt.NbtIo;
import net.minecraft.nbt.NbtSizeTracker;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Set;
import java.util.UUID;
import java.util.zip.ZipEntry;
import java.util.zip.ZipOutputStream;

import static org.junit.jupiter.api.Assertions.*;

final class HandoffArchiveTest {
    @TempDir Path root;

    @Test
    void transferredWorldKeepsPlayerIdentitiesAndUsesTheNewHostProfile() throws IOException {
        Path world = Files.createDirectory(root.resolve("old"));
        var identities = WorldIdentities.open(world);
        UUID original = identities.claim(11, "OldHost", UUID.randomUUID()).uuid();
        UUID guest = identities.claim(22, "NewHost", null).uuid();
        Files.writeString(world.resolve("enderlink/host-steam-id"), "11\n");
        Files.createDirectories(world.resolve("enderlink/backups"));
        Files.writeString(world.resolve("enderlink/backups/old.zip"), "excluded");
        Files.writeString(world.resolve("session.lock"), "excluded");
        Files.createDirectory(world.resolve("playerdata"));
        Files.writeString(world.resolve("playerdata/" + original + ".dat"), "original inventory");
        Files.writeString(world.resolve("playerdata/" + guest + ".dat"), "successor inventory");
        var data = new NbtCompound();
        data.putString("LevelName", "Our world");
        data.put("Player", new NbtCompound());
        var level = new NbtCompound();
        level.put("Data", data);
        NbtIo.writeCompressed(level, world.resolve("level.dat"));

        Path received = Files.createDirectory(root.resolve("received"));
        HandoffArchive.extract(HandoffArchive.create(world), received);
        UUID launcher = UUID.randomUUID();
        HandoffArchive.adopt(received, 11, 22, launcher, Set.of(22L));
        assertEquals("11", Files.readString(world.resolve("enderlink/host-steam-id")).strip());
        assertEquals("22", Files.readString(received.resolve("enderlink/host-steam-id")).strip());
        assertEquals(launcher.toString(), Files.readString(received.resolve("enderlink/host-launcher-id")).strip());
        assertEquals(guest, WorldIdentities.open(received).find(22).uuid());
        assertEquals(original, WorldIdentities.open(received).find(11).uuid());
        assertTrue(JoinProtection.load(received).permits(11, true, false));
        assertFalse(NbtIo.readCompressed(received.resolve("level.dat"), NbtSizeTracker.of(10000))
                .getCompound("Data").contains("Player"));
        assertFalse(Files.exists(received.resolve("session.lock")));
        assertFalse(Files.exists(received.resolve("enderlink/backups")));
    }

    @Test
    void archiveCannotWriteOutsideTheStagingFolder() throws IOException {
        Path archive = root.resolve("bad.zip");
        try (var zip = new ZipOutputStream(Files.newOutputStream(archive))) {
            zip.putNextEntry(new ZipEntry("../surprise"));
            zip.write(1);
        }
        Path staging = Files.createDirectory(root.resolve("staging"));
        assertThrows(IOException.class, () -> HandoffArchive.extract(archive, staging));
        assertFalse(Files.exists(root.resolve("surprise")));
    }
}
