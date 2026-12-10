package dev.enderlink.world;

import net.minecraft.nbt.NbtIo;
import net.minecraft.nbt.NbtSizeTracker;

import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.nio.channels.FileChannel;
import java.nio.file.FileVisitResult;
import java.nio.file.Files;
import java.nio.file.LinkOption;
import java.nio.file.Path;
import java.nio.file.SimpleFileVisitor;
import java.nio.file.StandardCopyOption;
import java.nio.file.StandardOpenOption;
import java.nio.file.attribute.BasicFileAttributes;
import java.util.HashSet;
import java.util.Locale;
import java.util.Set;
import java.util.UUID;
import java.util.zip.ZipEntry;
import java.util.zip.ZipInputStream;
import java.util.zip.ZipOutputStream;

public final class HandoffArchive {
    public static final long MAX_ARCHIVE = 256 * 1024 * 1024L;
    private static final long MAX_EXPANDED = 2L * 1024 * 1024 * 1024;
    private static final int MAX_FILES = 50_000;

    private HandoffArchive() {}

    public static Path create(Path world) throws IOException {
        Path archive = Files.createTempFile(world, ".enderlink-pass-", ".tmp");
        try {
            try (var file = Files.newOutputStream(archive);
                 var zip = new ZipOutputStream(new java.io.FilterOutputStream(file) {
                     private long bytes;
                     @Override public void write(int value) throws IOException {
                         limit(1);
                         out.write(value);
                     }
                     @Override public void write(byte[] data, int offset, int count) throws IOException {
                         limit(count);
                         out.write(data, offset, count);
                     }
                     private void limit(int count) throws IOException {
                         bytes += count;
                         if (bytes > MAX_ARCHIVE) throw new IOException("This save exceeds the 256 MiB handoff limit.");
                     }
                 })) {
                Files.walkFileTree(world, new SimpleFileVisitor<>() {
                    private int files;
                    private long remaining = MAX_EXPANDED;
                    @Override
                    public FileVisitResult preVisitDirectory(Path folder, BasicFileAttributes attrs) {
                        return folder.equals(world.resolve("enderlink/backups")) ? FileVisitResult.SKIP_SUBTREE : FileVisitResult.CONTINUE;
                    }
                    @Override
                    public FileVisitResult visitFile(Path file, BasicFileAttributes attrs) throws IOException {
                        if (file.equals(archive)) return FileVisitResult.CONTINUE;
                        String name = world.relativize(file).toString().replace('\\', '/');
                        if (name.equals("session.lock") || name.equals("level.dat_old") || name.startsWith(".enderlink-pass-")) {
                            return FileVisitResult.CONTINUE;
                        }
                        if (!attrs.isRegularFile() || ++files > MAX_FILES) throw new IOException("This save contains unsupported files.");
                        validate(name);
                        zip.putNextEntry(new ZipEntry(name));
                        try (var input = Files.newInputStream(file, LinkOption.NOFOLLOW_LINKS)) {
                            remaining -= copy(input, zip, remaining);
                        }
                        zip.closeEntry();
                        return FileVisitResult.CONTINUE;
                    }
                });
            }
            try (var channel = FileChannel.open(archive, StandardOpenOption.WRITE)) { channel.force(true); }
            return archive;
        } catch (IOException | RuntimeException error) {
            Files.deleteIfExists(archive);
            throw error;
        }
    }

    public static void extract(Path archive, Path target) throws IOException {
        if (Files.size(archive) > MAX_ARCHIVE) throw new IOException("The world's archive is too large.");
        var seen = new HashSet<String>();
        long remaining = MAX_EXPANDED;
        try (var zip = new ZipInputStream(Files.newInputStream(archive))) {
            for (ZipEntry entry; (entry = zip.getNextEntry()) != null; zip.closeEntry()) {
                String name = entry.getName();
                validate(name);
                if (entry.isDirectory() || !seen.add(name.toLowerCase(Locale.ROOT)) || seen.size() > MAX_FILES) {
                    throw new IOException("The world archive contains duplicate or unsupported files.");
                }
                Path child = target.resolve(name).normalize();
                if (!child.startsWith(target)) throw new IOException("The world archive contains an unsafe path.");
                Files.createDirectories(child.getParent());
                try (var out = Files.newOutputStream(child, StandardOpenOption.CREATE_NEW)) {
                    remaining -= copy(zip, out, remaining);
                }
            }
        }
        if (!seen.contains("level.dat")) throw new IOException("The handoff did not contain a Minecraft world save.");
    }

    public static void adopt(Path world, long previous, long successor, UUID launcher, Set<Long> connected) throws IOException {
        Path metadata = world.resolve("enderlink");
        Path owner = metadata.resolve("host-steam-id");
        if (!Files.readString(owner).strip().equals(Long.toUnsignedString(previous))) {
            throw new IOException("The handoff save does not belong to the sending Steam account.");
        }
        var identities = WorldIdentities.open(world);
        var old = identities.find(previous);
        var next = identities.find(successor);
        if (old == null || !Files.isRegularFile(world.resolve("playerdata/" + old.uuid() + ".dat"))) {
            throw new IOException("The original host's player save is missing. The world was not imported.");
        }
        if (next == null || !Files.isRegularFile(world.resolve("playerdata/" + next.uuid() + ".dat"))) {
            throw new IOException("The new host's player save is missing. Join the world before accepting a handoff.");
        }
        Path level = world.resolve("level.dat");
        var nbt = NbtIo.readCompressed(level, NbtSizeTracker.of(32 * 1024 * 1024L));
        var data = nbt.getCompound("Data");
        if (data.isEmpty()) throw new IOException("The handoff world metadata is damaged.");
        data.remove("Player");
        NbtIo.writeCompressed(nbt, level);
        Files.writeString(owner, Long.toUnsignedString(successor) + "\n");
        Files.writeString(metadata.resolve("host-launcher-id"), launcher.toString() + "\n");
        var saved = JoinProtection.load(world);
        var members = new HashSet<>(saved.whitelist());
        members.remove(successor);
        for (long peer : connected) {
            if (peer != successor && identities.find(peer) != null && members.size() < JoinProtection.MAX_WHITELIST_SIZE) {
                members.add(peer);
            }
        }
        if (members.size() < JoinProtection.MAX_WHITELIST_SIZE) members.add(previous);
        saved.withSettings(JoinProtection.Mode.MEMBERS_ONLY, Set.copyOf(members), saved.allowOffline()).save(world);
    }

    public static Path publish(Path staged, Path saves, UUID id) throws IOException {
        Path target = saves.resolve("EnderLink-" + id);
        if (Files.exists(target, LinkOption.NOFOLLOW_LINKS)) {
            throw new IOException("A copy of this handoff already exists in your saves.");
        }
        return Files.move(staged, target, StandardCopyOption.ATOMIC_MOVE);
    }

    public static void clear(Path folder) throws IOException {
        if (!Files.exists(folder, LinkOption.NOFOLLOW_LINKS)) return;
        Files.walkFileTree(folder, new SimpleFileVisitor<>() {
            @Override public FileVisitResult visitFile(Path file, BasicFileAttributes attrs) throws IOException {
                Files.delete(file);
                return FileVisitResult.CONTINUE;
            }
            @Override public FileVisitResult postVisitDirectory(Path path, IOException failure) throws IOException {
                if (failure != null) throw failure;
                Files.delete(path);
                return FileVisitResult.CONTINUE;
            }
        });
    }

    private static long copy(InputStream input, OutputStream output, long limit) throws IOException {
        byte[] bytes = new byte[8192];
        long count = 0;
        for (int length; (length = input.read(bytes)) != -1; ) {
            if ((count += length) > limit) throw new IOException("This save exceeds the 2 GiB unpacked handoff limit.");
            output.write(bytes, 0, length);
        }
        return count;
    }

    private static void validate(String name) throws IOException {
        if (name.isEmpty() || name.length() > 491) throw new IOException("Invalid world archive path.");
        for (String part : name.split("/", -1)) {
            if (part.isEmpty() || part.equals(".") || part.equals("..") || part.endsWith(".") || part.endsWith(" ")
                    || part.matches("(?i)(CON|PRN|AUX|NUL|COM[1-9¹²³]|LPT[1-9¹²³])(\\..*)?")
                    || part.chars().anyMatch(c -> c < 32 || "\\:<>|?*\"".indexOf(c) >= 0)) {
                throw new IOException("The world archive contains an unsafe file name.");
            }
        }
    }
}
