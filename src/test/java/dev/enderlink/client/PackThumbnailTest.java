package dev.enderlink.client;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.io.IOException;
import java.nio.ByteBuffer;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Base64;
import java.util.zip.ZipEntry;
import java.util.zip.ZipOutputStream;

import static org.junit.jupiter.api.Assertions.*;

final class PackThumbnailTest {
    private static final byte[] PNG = Base64.getDecoder().decode(
            "iVBORw0KGgoAAAANSUhEUgAAAAEAAAABCAYAAAAfFcSJAAAADUlEQVQI12P4z8DwHwAFgAI/ScLbtAAAAABJRU5ErkJggg==");

    @TempDir Path directory;

    @Test
    void loadsRootPreviewFromFolderAndZip() throws IOException {
        Files.write(directory.resolve("pack.png"), PNG);
        assertArrayEquals(PNG, PackThumbnail.read(directory));
        Path pack = directory.resolve("pack.zip");
        try (var output = new ZipOutputStream(Files.newOutputStream(pack))) {
            output.putNextEntry(new ZipEntry("pack.png"));
            output.write(PNG);
        }
        assertArrayEquals(PNG, PackThumbnail.read(pack));
    }

    @Test
    void skipsMissingInvalidAndOversizedPreviewDimensions() throws IOException {
        assertNull(PackThumbnail.read(directory));
        Path icon = directory.resolve("pack.png");
        Files.writeString(icon, "not a PNG");
        assertNull(PackThumbnail.read(directory));
        byte[] oversized = PNG.clone();
        ByteBuffer.wrap(oversized).putInt(16, 16_384);
        Files.write(icon, oversized);
        assertNull(PackThumbnail.read(directory));
    }
}
