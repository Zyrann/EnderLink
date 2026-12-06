package dev.enderlink.steam;

import com.codedisaster.steamworks.SteamAPI;
import com.codedisaster.steamworks.SteamException;
import com.sun.jna.Platform;

import java.io.IOException;
import java.nio.file.FileAlreadyExistsException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardOpenOption;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;

final class SteamBootstrap {
    private SteamBootstrap() {}

    static boolean initialize(int appId) throws IOException, SteamException {
        if (appId != 480 && !Boolean.getBoolean("enderlink.developmentSteam")) return SteamAPI.init();

        // Steam looks in the process working directory, even with a separate --gameDir.
        Path file = Path.of("steam_appid.txt").toAbsolutePath();
        String value = Integer.toUnsignedString(appId);
        try {
            Files.writeString(file, value + "\n", StandardOpenOption.CREATE_NEW, StandardOpenOption.WRITE);
        } catch (FileAlreadyExistsException existing) {
            if (!Files.readString(file).strip().equals(value)) {
                throw new IOException("A different Steam AppID is set in steam_appid.txt. Move that file and retry.");
            }
            return SteamAPI.init();
        } catch (IOException error) {
            throw new IOException("Minecraft couldn't write Steam's development AppID in its working folder.", error);
        }
        boolean initialized = false;
        try {
            initialized = SteamAPI.init();
            return initialized;
        } finally {
            try {
                Files.deleteIfExists(file);
            } catch (IOException error) {
                if (initialized) SteamAPI.shutdown();
                throw new IOException("Minecraft couldn't remove the temporary steam_appid.txt file. Remove it and retry.", error);
            }
        }
    }

    static boolean running() {
        try (var processes = ProcessHandle.allProcesses()) {
            return processes.anyMatch(process -> process.info().command().map(command -> {
                String name = Path.of(command).getFileName().toString().toLowerCase(Locale.ROOT);
                return name.equals("steam") || name.equals("steam.exe") || name.equals("steam_osx");
            }).orElse(false));
        }
    }

    static boolean start() {
        Path home = Path.of(System.getProperty("user.home"));
        List<List<String>> candidates = new ArrayList<>();
        if (Platform.isWindows()) {
            for (String variable : List.of("ProgramFiles(x86)", "ProgramFiles")) {
                String directory = System.getenv(variable);
                if (directory == null) continue;
                Path executable = Path.of(directory, "Steam", "steam.exe");
                if (Files.isRegularFile(executable)) candidates.add(List.of(executable.toString(), "-silent"));
            }
        } else if (Platform.isMac()) {
            if (Files.isDirectory(Path.of("/Applications/Steam.app"))) {
                candidates.add(List.of("open", "-g", "-a", "Steam", "--args", "-silent"));
            } else if (Files.isDirectory(home.resolve("Applications/Steam.app"))) {
                candidates.add(List.of("open", "-g", home.resolve("Applications/Steam.app").toString(), "--args", "-silent"));
            }
        } else {
            candidates.add(List.of("steam", "-silent"));
            Path executable = home.resolve(".steam/steam/steam.sh");
            if (Files.isExecutable(executable)) candidates.add(List.of(executable.toString(), "-silent"));
        }
        for (List<String> command : candidates) {
            try {
                new ProcessBuilder(command).redirectOutput(ProcessBuilder.Redirect.DISCARD)
                        .redirectError(ProcessBuilder.Redirect.DISCARD).start();
                return true;
            } catch (IOException ignored) {
                // Try the next installed launcher.
            }
        }
        return false;
    }
}
