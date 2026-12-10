package dev.enderlink.world;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Instant;
import java.util.concurrent.TimeUnit;
import java.util.zip.ZipFile;

import static org.junit.jupiter.api.Assertions.*;

class WorldBackupTest {
    @Test
    void roundTripsSettingsWithoutAffectingOtherWorlds(@TempDir Path root) throws IOException {
        Path first = Files.createDirectory(root.resolve("first"));
        Path second = Files.createDirectory(root.resolve("second"));
        var settings = new BackupSettings(10, 3);
        settings.save(first);

        assertEquals(settings, BackupSettings.load(first));
        assertEquals(BackupSettings.DEFAULT, BackupSettings.load(second));
        assertThrows(IllegalArgumentException.class, () -> new BackupSettings(-1, 3));
        assertThrows(IllegalArgumentException.class, () -> new BackupSettings(30, 0));
    }

    @Test
    void ignoresInactiveTimeAndReschedulesOnSettingsChanges() {
        var schedule = new WorldBackups.Schedule();
        var enabled = new BackupSettings(2, 5);
        var disabled = new BackupSettings(0, 5);
        long minute = TimeUnit.MINUTES.toNanos(1);

        assertFalse(schedule.due(enabled, 0));
        assertFalse(schedule.due(enabled, minute));
        assertTrue(schedule.due(enabled, 2 * minute));
        assertFalse(schedule.due(disabled, 10 * minute));
        assertFalse(schedule.due(enabled, 11 * minute));
        assertTrue(schedule.due(enabled, 13 * minute));
        schedule.reset();
        assertFalse(schedule.due(enabled, 30 * minute));
    }

    @Test
    void archivesTheWorldAndOnlyPrunesOwnedCompletedBackups(@TempDir Path root) throws IOException {
        Path world = Files.createDirectory(root.resolve("world"));
        Files.writeString(world.resolve("level.dat"), "world");
        Files.writeString(world.resolve("session.lock"), "lock");
        Path region = Files.createDirectories(world.resolve("region"));
        Files.writeString(region.resolve("r.0.0.mca"), "chunk");
        Path archives = Files.createDirectories(WorldBackupArchive.directory(world));
        Path unrelated = Files.writeString(archives.resolve("notes.zip"), "personal file");
        Path partial = Files.writeString(archives.resolve("enderlink-backup-123.part"), "interrupted");
        Path first = WorldBackupArchive.create(world, 2, Instant.parse("2026-01-01T00:00:00Z"));
        Path second = WorldBackupArchive.create(world, 2, Instant.parse("2026-01-01T00:10:00Z"));
        Path third = WorldBackupArchive.create(world, 2, Instant.parse("2026-01-01T00:20:00Z"));

        assertFalse(Files.exists(partial));
        assertFalse(Files.exists(first));
        assertTrue(Files.exists(second));
        assertTrue(Files.exists(unrelated));
        try (var zip = new ZipFile(third.toFile())) {
            assertNotNull(zip.getEntry("level.dat"));
            assertNotNull(zip.getEntry("region/r.0.0.mca"));
            assertNull(zip.getEntry("session.lock"));
            assertTrue(zip.stream().noneMatch(entry -> entry.getName().startsWith("enderlink/backups/")));
        }
    }

    @Test
    void failedSnapshotPreservesEarlierArchive(@TempDir Path world) throws IOException {
        Path metadata = Files.writeString(world.resolve("level.dat"), "world");
        Path healthy = WorldBackupArchive.create(world, 1, Instant.parse("2026-01-01T00:00:00Z"));
        Files.delete(metadata);

        assertThrows(IOException.class,
                () -> WorldBackupArchive.create(world, 1, Instant.parse("2026-01-01T00:10:00Z")));
        assertTrue(Files.isRegularFile(healthy));
        try (var files = Files.list(WorldBackupArchive.directory(world))) {
            assertEquals(1, files.count());
        }
    }
}
