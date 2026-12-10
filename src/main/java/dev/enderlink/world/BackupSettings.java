package dev.enderlink.world;

import java.io.ByteArrayInputStream;
import java.io.IOException;
import java.nio.channels.Channels;
import java.nio.channels.FileChannel;
import java.nio.file.Files;
import java.nio.file.LinkOption;
import java.nio.file.NoSuchFileException;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.nio.file.StandardOpenOption;
import java.util.Properties;

public record BackupSettings(int intervalMinutes, int retention) {
    public static final int MAX_INTERVAL = 240;
    public static final int MAX_RETENTION = 24;
    public static final BackupSettings DEFAULT = new BackupSettings(15, 5);
    private static final String FILE = "enderlink-backups.properties";
    private static final int MAX_FILE_BYTES = 4096;

    public BackupSettings {
        if (intervalMinutes < 0 || intervalMinutes > MAX_INTERVAL) {
            throw new IllegalArgumentException("Use a backup interval from 1 to " + MAX_INTERVAL + " minutes, or 0 to turn it off.");
        }
        if (retention < 1 || retention > MAX_RETENTION) {
            throw new IllegalArgumentException("Keep between 1 and " + MAX_RETENTION + " backups.");
        }
    }

    public static BackupSettings load(Path world) throws IOException {
        byte[] data;
        try (var input = Files.newInputStream(world.resolve(FILE), LinkOption.NOFOLLOW_LINKS)) {
            data = input.readNBytes(MAX_FILE_BYTES + 1);
        } catch (NoSuchFileException missing) {
            return DEFAULT;
        }
        try {
            if (data.length > MAX_FILE_BYTES) throw new IllegalArgumentException();
            var properties = new Properties();
            properties.load(new ByteArrayInputStream(data));
            if (!"1".equals(properties.getProperty("version"))) throw new IllegalArgumentException();
            return new BackupSettings(Integer.parseInt(properties.getProperty("intervalMinutes")),
                    Integer.parseInt(properties.getProperty("retention")));
        } catch (IllegalArgumentException invalid) {
            throw new IOException("This world's backup settings are invalid. Open Backups to save new settings.", invalid);
        }
    }

    public void save(Path world) throws IOException {
        var properties = new Properties();
        properties.setProperty("version", "1");
        properties.setProperty("intervalMinutes", Integer.toString(intervalMinutes));
        properties.setProperty("retention", Integer.toString(retention));
        Path stage = Files.createTempFile(world, "enderlink-backup-settings-", ".tmp");
        try {
            try (var channel = FileChannel.open(stage, StandardOpenOption.WRITE)) {
                properties.store(Channels.newOutputStream(channel), "EnderLink world backup settings");
                channel.force(true);
            }
            Files.move(stage, world.resolve(FILE), StandardCopyOption.REPLACE_EXISTING, StandardCopyOption.ATOMIC_MOVE);
        } catch (IOException | RuntimeException error) {
            try {
                Files.deleteIfExists(stage);
            } catch (IOException cleanup) {
                error.addSuppressed(cleanup);
            }
            throw error;
        }
    }
}
