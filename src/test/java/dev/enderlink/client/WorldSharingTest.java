package dev.enderlink.client;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.zip.ZipEntry;
import java.util.zip.ZipFile;
import java.util.zip.ZipOutputStream;

import static org.junit.jupiter.api.Assertions.*;

class WorldSharingTest {
    @Test
    void packagesSelectedFoldersAndExtractsIntoSeparateWorldSessions(@TempDir Path root) throws Exception {
        Path pack = Files.createDirectory(root.resolve("High Contrast"));
        Files.writeString(pack.resolve("pack.mcmeta"), "{\"pack\":{\"pack_format\":34,\"description\":\"Test\"}}");
        Path assets = Files.createDirectories(pack.resolve("assets/minecraft/textures"));
        Files.writeString(assets.resolve("test.txt"), "test");
        Path existingZip = root.resolve("Existing.zip");
        Files.write(existingZip, zip("pack.mcmeta",
                "{\"pack\":{\"pack_format\":34,\"description\":\"Existing\"}}".getBytes(StandardCharsets.UTF_8)));
        byte[] archive = WorldSharing.createArchive(List.of(pack, existingZip));
        try (var worldA = WorldSharing.extract(archive); var worldB = WorldSharing.extract(archive)) {
            assertEquals(2, worldA.packs().size());
            assertEquals(2, worldB.packs().size());
            assertNotEquals(worldA.packs().getFirst(), worldB.packs().getFirst());
            try (var unpacked = new ZipFile(worldA.packs().getFirst().toFile())) {
                assertNotNull(unpacked.getEntry("assets/minecraft/textures/test.txt"));
            }
            worldA.close();
            assertTrue(Files.exists(worldB.packs().getFirst()));
            assertFalse(Files.exists(worldA.packs().getFirst().getParent()));
        }
    }

    @Test
    void listsAvailablePacksWithoutRequiringAWorldZip(@TempDir Path root) throws Exception {
        Path gamePacks = Files.createDirectory(root.resolve("resourcepacks"));
        Path world = Files.createDirectory(root.resolve("world"));
        Path folder = Files.createDirectory(gamePacks.resolve("Folder Pack"));
        Files.writeString(folder.resolve("pack.mcmeta"), "{}");
        Path zip = Files.createFile(gamePacks.resolve("ZIP Pack.zip"));
        Files.createFile(gamePacks.resolve("unrelated.txt"));
        assertEquals(List.of(folder, zip), WorldSharing.availablePacks(gamePacks, world));
    }

    @Test
    void rejectsUnsafeArchiveEntriesAndBrokenPacks() throws Exception {
        assertThrows(IOException.class, () -> WorldSharing.extract(zip("../escape.zip", new byte[0])));
        assertThrows(IOException.class, () -> WorldSharing.extract(zip("pack-00.zip", new byte[100])));
        try (var empty = WorldSharing.extract(WorldSharing.createArchive(List.of()))) {
            assertTrue(empty.packs().isEmpty());
        }
    }

    private static byte[] zip(String name, byte[] contents) throws IOException {
        var bytes = new ByteArrayOutputStream();
        try (var zip = new ZipOutputStream(bytes)) {
            zip.putNextEntry(new ZipEntry(name));
            zip.write(contents);
        }
        return bytes.toByteArray();
    }
}
