package dev.enderlink.steam;

import com.codedisaster.steamworks.SteamAPI;
import com.codedisaster.steamworks.SteamLibraryLoader;
import com.sun.jna.NativeLibrary;
import com.sun.jna.Platform;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;

public final class SteamLibraries implements SteamLibraryLoader {
    private Path directory;
    private Path apiPath;
    private boolean loaded;

    public static boolean supportedPlatform() {
        String arch = System.getProperty("os.arch");
        return Platform.isWindows() && ("amd64".equals(arch) || "x86_64".equals(arch));
    }

    public NativeLibrary open() throws IOException {
        if (!loaded) {
            if (!supportedPlatform()) {
                throw new IOException("This EnderLink build requires Windows with 64-bit x86 Java.");
            }
            directory = Files.createTempDirectory("enderlink-steam-");
            directory.toFile().deleteOnExit();
            if (!SteamAPI.loadLibraries(this) || apiPath == null) {
                throw new IOException("Minecraft could not load EnderLink's Steam libraries.");
            }
            loaded = true;
        }
        return NativeLibrary.getInstance(apiPath.toString());
    }

    @Override
    public boolean loadLibrary(String name) {
        String fileName = System.mapLibraryName(name + "64");
        Path output = directory.resolve(fileName);
        try (var input = SteamAPI.class.getResourceAsStream("/" + fileName)) {
            if (input == null) throw new IOException("Missing native resource " + fileName);
            Files.copy(input, output);
            output.toFile().deleteOnExit();
            System.load(output.toString());
            if (name.equals("steam_api")) apiPath = output;
            return true;
        } catch (IOException error) {
            throw new IllegalStateException("Could not extract " + fileName, error);
        }
    }
}
