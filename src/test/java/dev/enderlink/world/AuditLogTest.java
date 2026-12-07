package dev.enderlink.world;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;

import static org.junit.jupiter.api.Assertions.*;

class AuditLogTest {
    @Test
    void reloadsHistoryAndStickyCheatsMarkerWithinTheWorld(@TempDir Path directory) throws IOException {
        Path world = Files.createDirectory(directory.resolve("world"));
        Path otherWorld = Files.createDirectory(directory.resolve("another-world"));
        AuditLog audit = new AuditLog(world);
        audit.append("A vote passed.");
        assertFalse(audit.cheatsUsed());
        audit.recordUse("Used the time command.");

        AuditLog reopened = new AuditLog(world);
        assertTrue(reopened.cheatsUsed());
        assertEquals(2, reopened.recent().size());
        assertTrue(reopened.recent().get(0).contains("A vote passed."));
        assertTrue(reopened.recent().get(1).contains("Used the time command."));
        reopened.append("The session ended.");
        assertEquals(3, new AuditLog(world).recent().size());
        assertFalse(new AuditLog(otherWorld).cheatsUsed());
        assertTrue(new AuditLog(otherWorld).recent().isEmpty());
    }

    @Test
    void verifiesOlderRowsAndRejectsTamperedHistory(@TempDir Path world) throws IOException {
        AuditLog audit = new AuditLog(world);
        audit.append("Vote opened.");
        for (int index = 1; index <= 25; index++) {
            audit.append("Vote event " + index);
        }
        assertEquals(20, audit.recent().size());
        Path logFile = world.resolve("enderlink/audit.log");
        String original = Files.readString(logFile);
        Files.writeString(logFile, original.replace("Vote opened.", "Vote denied."));
        assertThrows(IOException.class, () -> new AuditLog(world));
    }

    @Test
    void userTextCannotCreateSpuriousLogRows(@TempDir Path world) throws IOException {
        AuditLog audit = new AuditLog(world);
        audit.append("User text\r\nA fake log row");
        assertEquals(1, Files.readAllLines(world.resolve("enderlink/audit.log")).size());
        assertEquals(audit.recent(), new AuditLog(world).recent());
    }

    @Test
    void olderInGamePagesRemainAvailableAfterReopening(@TempDir Path world) throws IOException {
        var audit = new AuditLog(world);
        for (int n = 1; n <= 42; n++) audit.append("Event " + n);
        var reopened = new AuditLog(world);
        assertEquals(3, reopened.page(0).pages());
        assertTrue(reopened.page(0).entries().getLast().endsWith("Event 42"));
        assertTrue(reopened.page(1).entries().getFirst().endsWith("Event 3"));
        assertEquals(2, reopened.page(2).entries().size());
        assertTrue(reopened.page(2).entries().getFirst().endsWith("Event 1"));
    }
}
