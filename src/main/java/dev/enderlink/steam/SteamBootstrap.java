package dev.enderlink.steam;

import com.codedisaster.steamworks.SteamAPI;
import com.codedisaster.steamworks.SteamException;

import java.io.IOException;
import java.nio.file.FileAlreadyExistsException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardOpenOption;
import java.util.ArrayList;
import java.util.List;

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
                return Path.of(command).getFileName().toString().equalsIgnoreCase("steam.exe");
            }).orElse(false));
        }
    }

    static boolean start() {
        List<String> candidates = new ArrayList<>();
        for (String variable : List.of("ProgramFiles(x86)", "ProgramFiles")) {
            String directory = System.getenv(variable);
            if (directory == null) continue;
            Path executable = Path.of(directory, "Steam", "steam.exe");
            if (Files.isRegularFile(executable)) candidates.add(executable.toString());
        }
        for (String executable : candidates) {
            try {
                new ProcessBuilder(executable, "-silent").redirectOutput(ProcessBuilder.Redirect.DISCARD)
                        .redirectError(ProcessBuilder.Redirect.DISCARD).start();
                return true;
            } catch (IOException ignored) {
                // Try the next installed launcher.
            }
        }
        return false;
    }
}
