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

    public NativeLibrary open() throws IOException {
        if (!loaded) {
            String os = System.getProperty("os.name");
            String arch = System.getProperty("os.arch");
            boolean x64 = arch.equals("amd64") || arch.equals("x86_64");
            boolean appleArm = Platform.isMac() && (arch.equals("aarch64") || arch.equals("arm64"));
            if (!(x64 || appleArm) || !(Platform.isWindows() || Platform.isLinux() || Platform.isMac())) {
                throw new IOException("EnderLink's Steam libraries are unavailable for " + os + " " + arch + ".");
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
        String fileName = System.mapLibraryName(Platform.isWindows() ? name + "64" : name);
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
