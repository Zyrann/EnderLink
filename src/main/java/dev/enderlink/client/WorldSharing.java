package dev.enderlink.client;

import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.nio.file.Files;
import java.nio.file.LinkOption;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashSet;
import java.util.List;
import java.util.Locale;
import java.util.zip.Deflater;
import java.util.zip.ZipEntry;
import java.util.zip.ZipException;
import java.util.zip.ZipFile;
import java.util.zip.ZipInputStream;
import java.util.zip.ZipOutputStream;

final class WorldSharing {
    static final int MAX_PACKS = 16;
    static final int MAX_ARCHIVE = 16 * 1024 * 1024;
    static final byte[] NO_PACKS = new byte[0];
    private static final long MAX_EXPANDED = 128L * 1024 * 1024;
    private static final int MAX_ENTRIES = 50_000;
    private static final int MAX_METADATA = 128 * 1024;
    private static final LinkOption NO_LINKS = LinkOption.NOFOLLOW_LINKS;

    static List<Path> availablePacks(Path packDir, Path world) throws IOException {
        var packs = new ArrayList<Path>();
        if (Files.isDirectory(packDir)) {
            try (var children = Files.list(packDir)) {
                packs.addAll(children.filter(WorldSharing::isPack)
                        .sorted(Comparator.comparing(path -> path.getFileName().toString(), String.CASE_INSENSITIVE_ORDER))
                        .toList());
            }
        }
        Path worldPack = world.resolve("resources.zip");
        if (isPack(worldPack)) packs.add(worldPack);
        return List.copyOf(packs);
    }

    static boolean isPack(Path path) {
        return Files.isDirectory(path, NO_LINKS) && Files.isRegularFile(path.resolve("pack.mcmeta"), NO_LINKS)
                || Files.isRegularFile(path, NO_LINKS)
                && path.getFileName().toString().toLowerCase(Locale.ROOT).endsWith(".zip");
    }

    static byte[] createArchive(List<Path> sources) throws IOException {
        if (sources.isEmpty()) return NO_PACKS;
        if (sources.size() > MAX_PACKS) throw new IOException("Select at most " + MAX_PACKS + " resource packs.");
        var packed = new ByteArrayOutputStream();
        var expanded = new Budget(MAX_EXPANDED, "Selected resource packs are too large when opened.");
        try (var archive = new ZipOutputStream(packed)) {
            archive.setLevel(Deflater.NO_COMPRESSION);
            for (int index = 0; index < sources.size(); index++) {
                Path source = sources.get(index);
                String name = source.getFileName().toString();
                try {
                    archive.putNextEntry(new ZipEntry(member(index)));
                    if (Files.isDirectory(source, NO_LINKS)) {
                        archive.write(zipFolder(source, expanded));
                    } else if (isPack(source)) {
                        validatePack(source, expanded);
                        try (var input = Files.newInputStream(source, NO_LINKS)) {
                            copy(input, archive, new Budget(MAX_ARCHIVE - packed.size(),
                                    "The resource pack archive exceeds the 16 MiB sharing limit."));
                        }
                    } else {
                        throw new IOException("It is no longer a resource pack folder or ZIP.");
                    }
                    archive.closeEntry();
                    checkArchiveSize(packed.size());
                } catch (IOException error) {
                    throw new IOException("Couldn't share " + name + ". " + error.getMessage(), error);
                }
            }
        }
        checkArchiveSize(packed.size());
        return packed.toByteArray();
    }

    static Extracted extract(byte[] archive) throws IOException {
        if (archive.length == 0) return new Extracted(null, List.of());
        checkArchiveSize(archive.length);
        Path directory = Files.createTempDirectory("enderlink-world-packs-");
        directory.toFile().deleteOnExit();
        var packs = new ArrayList<Path>();
        var compressed = new Budget(MAX_ARCHIVE, "The host's resource pack archive expands beyond the transfer limit.");
        var expanded = new Budget(MAX_EXPANDED, "The host's resource packs are too large when opened.");
        try (var zip = new ZipInputStream(new ByteArrayInputStream(archive))) {
            for (var entry = zip.getNextEntry(); entry != null; entry = zip.getNextEntry()) {
                String name = member(packs.size());
                if (packs.size() >= MAX_PACKS || entry.isDirectory() || !name.equals(entry.getName())) {
                    throw new IOException("The host's resource pack archive contains an unexpected file.");
                }
                Path pack = directory.resolve(name);
                packs.add(pack);
                pack.toFile().deleteOnExit();
                try (var output = Files.newOutputStream(pack)) { copy(zip, output, compressed); }
                validatePack(pack, expanded);
            }
            if (packs.isEmpty()) throw new IOException("The host's resource pack archive is empty or damaged.");
            return new Extracted(directory, List.copyOf(packs));
        } catch (IOException | RuntimeException error) {
            try {
                new Extracted(directory, packs).close();
            } catch (IOException cleanup) {
                error.addSuppressed(cleanup);
            }
            if (error instanceof ZipException || error instanceof IllegalArgumentException) {
                throw new IOException("The host's resource pack archive is damaged.", error);
            }
            throw error;
        }
    }

    record Extracted(Path directory, List<Path> packs) implements AutoCloseable {
        @Override
        public void close() throws IOException {
            IOException failure = null;
            for (Path pack : packs) {
                try {
                    Files.deleteIfExists(pack);
                } catch (IOException error) {
                    failure = error;
                }
            }
            if (failure != null) throw failure;
            if (directory != null) Files.deleteIfExists(directory);
        }
    }

    private static byte[] zipFolder(Path source, Budget expanded) throws IOException {
        Path metadata = source.resolve("pack.mcmeta");
        if (!Files.isRegularFile(metadata, NO_LINKS) || Files.size(metadata) > MAX_METADATA) {
            throw new IOException("The folder needs a readable pack.mcmeta of at most 128 KiB at its root.");
        }
        var bytes = new ByteArrayOutputStream();
        Path realRoot = source.toRealPath();
        try (var zip = new ZipOutputStream(bytes); var tree = Files.walk(source)) {
            var paths = tree.iterator();
            int entries = 0;
            while (paths.hasNext()) {
                Path path = paths.next();
                if (++entries > MAX_ENTRIES) throw new IOException("The resource pack contains too many files.");
                if (Files.isSymbolicLink(path) || !path.toRealPath().startsWith(realRoot)) {
                    throw new IOException("The resource pack folder contains a link outside its own files.");
                }
                if (!Files.isRegularFile(path, NO_LINKS)) continue;
                String name = source.relativize(path).toString().replace(java.io.File.separatorChar, '/');
                zip.putNextEntry(new ZipEntry(name));
                try (var input = Files.newInputStream(path, NO_LINKS)) {
                    copy(input, zip, expanded, bytes);
                }
                zip.closeEntry();
            }
        } catch (java.io.UncheckedIOException error) {
            throw error.getCause();
        }
        checkArchiveSize(bytes.size());
        return bytes.toByteArray();
    }

    private static void validatePack(Path pack, Budget expanded) throws IOException {
        try (var zip = new ZipFile(pack.toFile())) {
            var metadata = zip.getEntry("pack.mcmeta");
            if (metadata == null || metadata.isDirectory() || metadata.getSize() > MAX_METADATA) {
                throw new IOException("The resource pack ZIP needs a readable pack.mcmeta at its root.");
            }
            if (zip.size() > MAX_ENTRIES) throw new IOException("The resource pack contains too many files.");
            var names = new HashSet<String>();
            for (var entries = zip.entries(); entries.hasMoreElements();) {
                var entry = entries.nextElement();
                if (!names.add(entry.getName())) throw new IOException("The resource pack contains duplicate files.");
                try (var input = zip.getInputStream(entry)) { copy(input, OutputStream.nullOutputStream(), expanded); }
            }
        } catch (ZipException error) {
            throw new IOException("The resource pack isn't a readable ZIP file.", error);
        }
    }

    private static void copy(InputStream input, OutputStream output, Budget budget) throws IOException {
        copy(input, output, budget, null);
    }

    private static void copy(InputStream input, OutputStream output, Budget budget, ByteArrayOutputStream archive)
            throws IOException {
        byte[] buffer = new byte[8192];
        for (int count; (count = input.read(buffer)) != -1;) {
            budget.consume(count);
            output.write(buffer, 0, count);
            if (archive != null) checkArchiveSize(archive.size());
        }
    }

    private static String member(int index) {
        return String.format(Locale.ROOT, "pack-%02d.zip", index);
    }

    private static void checkArchiveSize(int size) throws IOException {
        if (size > MAX_ARCHIVE) throw new IOException("The resource pack archive exceeds the 16 MiB sharing limit.");
    }

    private static final class Budget {
        private long remaining;
        private final String message;

        Budget(long remaining, String message) {
            this.remaining = remaining;
            this.message = message;
        }

        void consume(int bytes) throws IOException {
            remaining -= bytes;
            if (remaining < 0) throw new IOException(message);
        }
    }
}
