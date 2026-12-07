package dev.enderlink.steam;

import com.sun.jna.Native;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.nio.file.Path;

import static org.junit.jupiter.api.Assertions.assertDoesNotThrow;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assumptions.assumeTrue;

class SteamBootstrapTest {
    @Test
    void windowsLaunchStructureMatchesTheX64Layout() {
        assumeTrue(Native.POINTER_SIZE == 8);
        assertEquals(112, new SteamBootstrap.ShellExecuteInfo().size());
    }

    @Test
    void shutdownDoesNotRunSteamWithoutAnOwnedProcess(@TempDir Path folder) {
        var launch = new SteamBootstrap.StartedSteam(folder.resolve("steam.exe"), null);
        assertDoesNotThrow(launch::shutdown);
    }
}
