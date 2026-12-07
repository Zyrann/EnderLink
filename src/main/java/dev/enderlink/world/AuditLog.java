package dev.enderlink.world;

import java.io.IOException;
import java.nio.ByteBuffer;
import java.nio.channels.FileChannel;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.LinkOption;
import java.nio.file.NoSuchFileException;
import java.nio.file.Path;
import java.nio.file.StandardOpenOption;
import java.nio.file.attribute.BasicFileAttributes;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.time.Instant;
import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.HexFormat;
import java.util.List;

/** Verifies the world audit log on open and keeps a short history for in-game display. */
public final class AuditLog {
    private static final int RECENT_LIMIT = 20;
    private static final String INITIAL_HASH = "0".repeat(64);

    private final Path log;
    private final Path marker;
    private final ArrayDeque<String> recent = new ArrayDeque<>(RECENT_LIMIT);
    private String lastHash = INITIAL_HASH;
    private boolean cheatsUsed;
    private IOException writeFailure;
    private long entryCount;

    public record Page(int index, int pages, List<String> entries) {}

    public AuditLog(Path world) throws IOException {
        Path directory = Files.createDirectories(world.resolve("enderlink"));
        if (!Files.isDirectory(directory, LinkOption.NOFOLLOW_LINKS)) {
            throw new IOException("The world's EnderLink data path must be a directory.");
        }
        log = directory.resolve("audit.log");
        marker = directory.resolve("cheats-used");
        cheatsUsed = existsAsFile(marker);
        if (existsAsFile(log)) {
            verifyLog();
        }
    }

    public synchronized void append(String message) throws IOException {
        requireWritable();
        String line = Instant.now() + " " + singleLine(message);
        String hash = hash(lastHash, line);
        ByteBuffer bytes = StandardCharsets.UTF_8.encode(hash + "\t" + line + "\n");
        try (var channel = FileChannel.open(log, StandardOpenOption.CREATE, StandardOpenOption.APPEND,
                LinkOption.NOFOLLOW_LINKS)) {
            while (bytes.hasRemaining()) {
                channel.write(bytes);
            }
            channel.force(true);
        } catch (IOException failure) {
            writeFailure = failure;
            throw failure;
        }
        lastHash = hash;
        remember(line);
        entryCount++;
    }

    public synchronized void recordUse(String message) throws IOException {
        requireWritable();
        if (!cheatsUsed) {
            // Put the persistent marker on disk before the server executes the command.
            try (var channel = FileChannel.open(marker, StandardOpenOption.CREATE_NEW, StandardOpenOption.WRITE)) {
                ByteBuffer bytes = StandardCharsets.UTF_8.encode("EnderLink voted command access was used.\n");
                while (bytes.hasRemaining()) {
                    channel.write(bytes);
                }
                channel.force(true);
            } catch (IOException failure) {
                writeFailure = failure;
                throw failure;
            }
            cheatsUsed = true;
        }
        append(message);
    }

    public synchronized List<String> recent() {
        return List.copyOf(recent);
    }

    public synchronized boolean cheatsUsed() {
        return cheatsUsed;
    }

    /** Page zero is the newest page. Entries within a page are in chronological order. */
    public synchronized Page page(int requested) throws IOException {
        int pages = Math.max(1, Math.toIntExact((entryCount + RECENT_LIMIT - 1) / RECENT_LIMIT));
        int index = Math.clamp(requested, 0, pages - 1);
        if (index == 0) return new Page(index, pages, recent());
        long end = entryCount - (long) index * RECENT_LIMIT;
        long start = Math.max(0, end - RECENT_LIMIT);
        var result = new ArrayList<String>();
        try (var reader = Files.newBufferedReader(log)) {
            for (long i = 0; i < end; i++) {
                String row = reader.readLine();
                if (row == null || row.length() <= INITIAL_HASH.length() || row.charAt(INITIAL_HASH.length()) != '\t') {
                    throw invalidEntry(i + 1);
                }
                if (i >= start) result.add(row.substring(INITIAL_HASH.length() + 1));
            }
        }
        return new Page(index, pages, List.copyOf(result));
    }

    private void verifyLog() throws IOException {
        try (var channel = FileChannel.open(log, StandardOpenOption.READ, LinkOption.NOFOLLOW_LINKS)) {
            long size = channel.size();
            if (size > 0) {
                ByteBuffer terminator = ByteBuffer.allocate(1);
                if (channel.read(terminator, size - 1) != 1 || terminator.get(0) != '\n') {
                    throw new IOException("The EnderLink audit log ends with an incomplete entry.");
                }
            }
        }
        try (var reader = Files.newBufferedReader(log)) {
            long lineNumber = 0;
            String row;
            while ((row = reader.readLine()) != null) {
                lineNumber++;
                if (row.length() <= INITIAL_HASH.length() || row.charAt(INITIAL_HASH.length()) != '\t') {
                    throw invalidEntry(lineNumber);
                }
                String recordedHash = row.substring(0, INITIAL_HASH.length());
                String line = row.substring(INITIAL_HASH.length() + 1);
                if (!hash(lastHash, line).equals(recordedHash)) {
                    throw invalidEntry(lineNumber);
                }
                lastHash = recordedHash;
                remember(line);
                entryCount++;
            }
        }
    }

    private void requireWritable() throws IOException {
        if (writeFailure != null) {
            throw new IOException("A previous EnderLink audit write failed.", writeFailure);
        }
    }

    private void remember(String line) {
        if (recent.size() == RECENT_LIMIT) {
            recent.removeFirst();
        }
        recent.addLast(line);
    }

    private static IOException invalidEntry(long lineNumber) {
        return new IOException("Invalid EnderLink audit log entry on line " + lineNumber + ".");
    }

    private static boolean existsAsFile(Path file) throws IOException {
        try {
            if (!Files.readAttributes(file, BasicFileAttributes.class, LinkOption.NOFOLLOW_LINKS).isRegularFile()) {
                throw new IOException("Expected a regular EnderLink world file for " + file.getFileName() + ".");
            }
            return true;
        } catch (NoSuchFileException absent) {
            return false;
        }
    }

    private static String singleLine(String message) {
        var result = new StringBuilder(message.length());
        message.codePoints().forEach(character -> result.appendCodePoint(
                Character.isISOControl(character) || character == '\u2028' || character == '\u2029' ? ' ' : character));
        return result.toString();
    }

    private static String hash(String previous, String line) {
        try {
            var digest = MessageDigest.getInstance("SHA-256");
            digest.update(previous.getBytes(StandardCharsets.US_ASCII));
            return HexFormat.of().formatHex(digest.digest(line.getBytes(StandardCharsets.UTF_8)));
        } catch (NoSuchAlgorithmException impossible) {
            throw new IllegalStateException("The Java runtime does not support SHA-256.", impossible);
        }
    }
}
