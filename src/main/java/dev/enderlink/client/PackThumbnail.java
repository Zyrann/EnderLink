package dev.enderlink.client;

import java.io.IOException;
import java.io.InputStream;
import java.nio.ByteBuffer;
import java.nio.file.Files;
import java.nio.file.LinkOption;
import java.nio.file.Path;
import java.util.zip.ZipFile;

final class PackThumbnail {
    private static final int MAX_BYTES = 1024 * 1024;
    private static final int MAX_DIMENSION = 512;

    static byte[] read(Path pack) throws IOException {
        if (Files.isDirectory(pack, LinkOption.NOFOLLOW_LINKS)) {
            Path icon = pack.resolve("pack.png");
            if (!Files.isRegularFile(icon, LinkOption.NOFOLLOW_LINKS)) return null;
            try (var input = Files.newInputStream(icon, LinkOption.NOFOLLOW_LINKS)) {
                return readPng(input);
            }
        }
        if (!Files.isRegularFile(pack, LinkOption.NOFOLLOW_LINKS)) return null;
        try (var zip = new ZipFile(pack.toFile())) {
            var icon = zip.getEntry("pack.png");
            if (icon == null || icon.isDirectory() || icon.getSize() > MAX_BYTES) return null;
            try (var input = zip.getInputStream(icon)) {
                return readPng(input);
            }
        }
    }

    private static byte[] readPng(InputStream input) throws IOException {
        byte[] png = input.readNBytes(MAX_BYTES + 1);
        if (png.length < 24 || png.length > MAX_BYTES) return null;
        var header = ByteBuffer.wrap(png);
        if (header.getLong() != 0x89504e470d0a1a0aL || header.getInt() != 13 || header.getInt() != 0x49484452) return null;
        int width = header.getInt();
        int height = header.getInt();
        return width > 0 && width <= MAX_DIMENSION && height > 0 && height <= MAX_DIMENSION ? png : null;
    }
}
