package dev.enderlink.world;

import java.io.BufferedOutputStream;
import java.io.File;
import java.io.IOException;
import java.nio.channels.Channels;
import java.nio.channels.FileChannel;
import java.nio.file.FileAlreadyExistsException;
import java.nio.file.FileVisitResult;
import java.nio.file.Files;
import java.nio.file.LinkOption;
import java.nio.file.Path;
import java.nio.file.SimpleFileVisitor;
import java.nio.file.StandardCopyOption;
import java.nio.file.StandardOpenOption;
import java.nio.file.attribute.BasicFileAttributes;
import java.time.Instant;
import java.time.ZoneOffset;
import java.time.format.DateTimeFormatter;
import java.util.Comparator;
import java.util.Locale;
import java.util.UUID;
import java.util.regex.Pattern;
import java.util.zip.Deflater;
import java.util.zip.ZipEntry;
import java.util.zip.ZipOutputStream;

final class WorldBackupArchive {
    private static final String PREFIX = "enderlink-backup-";
    private static final DateTimeFormatter TIMESTAMP = DateTimeFormatter
            .ofPattern("uuuuMMdd-HHmmss-SSS", Locale.ROOT).withZone(ZoneOffset.UTC);
    private static final Pattern COMPLETE = Pattern.compile(
            PREFIX + "[0-9]{8}-[0-9]{6}-[0-9]{3}-[0-9a-f]{8}-(?:[0-9a-f]{4}-){3}[0-9a-f]{12}\\.zip");
    private static final Pattern PARTIAL = Pattern.compile(PREFIX + "[0-9]+\\.part");

    private WorldBackupArchive() {}

    static Path directory(Path world) { return world.resolve("enderlink").resolve("backups"); }

    static Path create(Path world, int retention, Instant now) throws IOException {
        world = world.toAbsolutePath().normalize();
        if (!Files.isDirectory(world, LinkOption.NOFOLLOW_LINKS)) {
            throw new IOException("EnderLink needs a regular world folder to create a backup.");
        }
        if (retention < 1 || retention > BackupSettings.MAX_RETENTION) {
            throw new IOException("The world has an invalid backup count.");
        }
        if (!Files.isRegularFile(world.resolve("level.dat"), LinkOption.NOFOLLOW_LINKS)) {
            throw new IOException("The world is missing level.dat. Save the world before backing it up.");
        }
        Path backups = directory(world);
        requireDirectory(backups.getParent());
        requireDirectory(backups);
        cleanInterruptedWrites(backups);
        Path target = backups.resolve(PREFIX + TIMESTAMP.format(now) + "-" + UUID.randomUUID() + ".zip");
        Path stage = Files.createTempFile(backups, PREFIX, ".part");
        try {
            writeArchive(world, backups, stage);
            Files.move(stage, target, StandardCopyOption.ATOMIC_MOVE);
        } catch (IOException | RuntimeException error) {
            try {
                Files.deleteIfExists(stage);
            } catch (IOException cleanup) {
                error.addSuppressed(cleanup);
            }
            throw error;
        }
        prune(backups, retention, target);
        return target;
    }

    private static void requireDirectory(Path path) throws IOException {
        try {
            Files.createDirectory(path);
        } catch (FileAlreadyExistsException exists) {
            if (!Files.isDirectory(path, LinkOption.NOFOLLOW_LINKS)) {
                throw new IOException("The EnderLink backup directory is blocked by a file or link.", exists);
            }
        }
    }

    private static void writeArchive(Path world, Path backups, Path stage) throws IOException {
        Path lock = world.resolve("session.lock");
        try (var channel = FileChannel.open(stage, StandardOpenOption.WRITE);
             var buffered = new BufferedOutputStream(Channels.newOutputStream(channel), 64 * 1024);
             var zip = new ZipOutputStream(buffered)) {
            zip.setLevel(Deflater.BEST_SPEED);
            Files.walkFileTree(world, new SimpleFileVisitor<>() {
                @Override
                public FileVisitResult preVisitDirectory(Path directory, BasicFileAttributes attributes) {
                    return directory.equals(backups) ? FileVisitResult.SKIP_SUBTREE : FileVisitResult.CONTINUE;
                }

                @Override
                public FileVisitResult visitFile(Path file, BasicFileAttributes attributes) throws IOException {
                    if (attributes.isRegularFile() && !file.equals(lock)) {
                        String entryName = world.relativize(file).toString().replace(File.separatorChar, '/');
                        var entry = new ZipEntry(entryName);
                        entry.setLastModifiedTime(attributes.lastModifiedTime());
                        zip.putNextEntry(entry);
                        try (var input = Files.newInputStream(file, LinkOption.NOFOLLOW_LINKS)) {
                            input.transferTo(zip);
                        }
                        zip.closeEntry();
                    }
                    return FileVisitResult.CONTINUE;
                }
            });
            zip.finish();
            zip.flush();
            channel.force(true);
        }
    }

    private static void cleanInterruptedWrites(Path directory) throws IOException {
        try (var paths = Files.list(directory)) {
            for (Path path : paths.filter(file -> isOwned(file, PARTIAL)).toList()) Files.deleteIfExists(path);
        }
    }

    private static void prune(Path directory, int count, Path created) throws IOException {
        try (var paths = Files.list(directory)) {
            // Keep the just-written snapshot even if the system clock moved backwards.
            var expired = paths.filter(path -> !path.equals(created) && isOwned(path, COMPLETE))
                    .sorted(Comparator.reverseOrder()).skip(count - 1L).toList();
            for (Path old : expired) Files.deleteIfExists(old);
        } catch (IOException error) {
            throw new IOException("The new backup was saved, but old backups could not be removed.", error);
        }
    }

    private static boolean isOwned(Path path, Pattern pattern) {
        return pattern.matcher(path.getFileName().toString()).matches()
                && Files.isRegularFile(path, LinkOption.NOFOLLOW_LINKS);
    }
}
