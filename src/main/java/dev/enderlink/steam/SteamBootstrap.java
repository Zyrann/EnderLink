package dev.enderlink.steam;

import com.codedisaster.steamworks.SteamAPI;
import com.codedisaster.steamworks.SteamException;
import com.sun.jna.NativeLibrary;
import com.sun.jna.Pointer;
import com.sun.jna.Structure;
import com.sun.jna.WString;
import com.sun.jna.win32.W32APIOptions;

import java.io.IOException;
import java.nio.file.FileAlreadyExistsException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardOpenOption;
import java.util.ArrayList;
import java.util.List;

final class SteamBootstrap {
    private static final int SEE_MASK_NOCLOSEPROCESS = 0x40;
    private static final int SEE_MASK_NOASYNC = 0x100;
    private static final int SEE_MASK_FLAG_NO_UI = 0x400;
    private static final int SW_SHOWMINNOACTIVE = 7;

    private SteamBootstrap() {}

    record StartedSteam(Path executable, ProcessHandle process) {
        void shutdown() throws IOException {
            if (process == null || !process.isAlive()) return;
            new ProcessBuilder(executable.toString(), "-shutdown")
                    .redirectOutput(ProcessBuilder.Redirect.DISCARD)
                    .redirectError(ProcessBuilder.Redirect.DISCARD).start();
        }
    }

    @Structure.FieldOrder({"cbSize", "fMask", "hwnd", "lpVerb", "lpFile", "lpParameters", "lpDirectory",
            "nShow", "hInstApp", "lpIDList", "lpClass", "hkeyClass", "dwHotKey", "hIcon", "hProcess"})
    public static final class ShellExecuteInfo extends Structure {
        public int cbSize, fMask;
        public Pointer hwnd;
        public WString lpVerb, lpFile, lpParameters, lpDirectory;
        public int nShow;
        public Pointer hInstApp, lpIDList, lpClass, hkeyClass;
        public int dwHotKey;
        public Pointer hIcon, hProcess;
    }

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

    static StartedSteam start() {
        List<Path> candidates = new ArrayList<>();
        for (String variable : List.of("ProgramFiles(x86)", "ProgramFiles")) {
            String directory = System.getenv(variable);
            if (directory == null) continue;
            Path executable = Path.of(directory, "Steam", "steam.exe");
            if (Files.isRegularFile(executable)) candidates.add(executable);
        }
        if (candidates.isEmpty()) return null;
        var shell = NativeLibrary.getInstance("shell32", W32APIOptions.UNICODE_OPTIONS);
        var kernel = NativeLibrary.getInstance("kernel32", W32APIOptions.UNICODE_OPTIONS);
        for (Path executable : candidates) {
            var launch = new ShellExecuteInfo();
            launch.cbSize = launch.size();
            launch.fMask = SEE_MASK_NOCLOSEPROCESS | SEE_MASK_NOASYNC | SEE_MASK_FLAG_NO_UI;
            launch.lpVerb = new WString("open");
            launch.lpFile = new WString(executable.toString());
            launch.lpParameters = new WString("-silent");
            launch.lpDirectory = new WString(executable.getParent().toString());
            launch.nShow = SW_SHOWMINNOACTIVE;
            launch.write();
            if (shell.getFunction("ShellExecuteExW").invokeInt(new Object[]{launch.getPointer()}) == 0) continue;
            launch.read();
            ProcessHandle process = null;
            if (launch.hProcess != null) {
                try {
                    int pid = kernel.getFunction("GetProcessId").invokeInt(new Object[]{launch.hProcess});
                    if (pid != 0) process = ProcessHandle.of(Integer.toUnsignedLong(pid)).orElse(null);
                } finally {
                    kernel.getFunction("CloseHandle").invokeInt(new Object[]{launch.hProcess});
                }
            }
            return new StartedSteam(executable, process);
        }
        return null;
    }
}
