package dev.enderlink.client;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.net.URI;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.util.List;
import java.util.zip.ZipEntry;
import java.util.zip.ZipOutputStream;

import static org.junit.jupiter.api.Assertions.*;

final class ModrinthInstallTest {
    @TempDir Path game;

    @Test
    void acceptsModrinthFilenamesWithBracketsAndRejectsUnsafeWindowsNames() {
        assertTrue(Modrinth.safeFilename("Example [Fabric] 1.21.1.jar"));
        assertFalse(Modrinth.safeFilename("../outside.jar"));
        assertFalse(Modrinth.safeFilename("nested\\mod.jar"));
        assertFalse(Modrinth.safeFilename("mod:stream.jar"));
        assertFalse(Modrinth.safeFilename("NUL.archive.jar"));
    }

    @Test
    void keepsVerifiedDownloadsWhenOtherFilesFail() throws Exception {
        var source = game.resolve("source.jar");
        try (var jar = new ZipOutputStream(Files.newOutputStream(source))) {
            jar.putNextEntry(new ZipEntry("fabric.mod.json"));
            jar.write("{\"schemaVersion\":1,\"id\":\"working\",\"version\":\"1\"}".getBytes(StandardCharsets.UTF_8));
        }
        String hash = Compatibility.sha512(source);
        var cdn = URI.create("https://cdn.modrinth.com/data/project/versions/version/file.jar");
        var broken = new Modrinth.Download(cdn, "broken.jar", "1".repeat(128), "broken");
        var working = new Modrinth.Download(cdn, "working.jar", hash, "working");
        var blocked = new Modrinth.Download(cdn, "blocked.jar", "2".repeat(128), "blocked");
        Path mods = Files.createDirectory(game.resolve("mods"));
        Files.writeString(mods.resolve("blocked.jar"), "Existing guest file");

        var failed = Modrinth.install(new Modrinth.Plan(List.of(broken, working, blocked), List.of()), game,
                (download, target) -> Files.copy(source, target, StandardCopyOption.REPLACE_EXISTING));

        assertEquals(2, failed.size());
        assertTrue(failed.get(0).contains("SHA-512"));
        assertTrue(failed.get(1).contains("already exists"));
        assertEquals(hash, Compatibility.sha512(mods.resolve("working.jar")));
        assertEquals("Existing guest file", Files.readString(mods.resolve("blocked.jar")));
        try (var files = Files.list(mods)) {
            assertEquals(List.of("blocked.jar", "working.jar"), files.map(Path::getFileName)
                    .map(Path::toString).sorted().toList());
        }
    }
}
