package dev.enderlink.client;

import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import com.google.gson.Gson;
import net.fabricmc.loader.api.FabricLoader;

import java.io.IOException;
import java.net.HttpURLConnection;
import java.net.URI;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.LinkOption;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.HashSet;
import java.util.stream.Collectors;
import java.util.zip.ZipFile;

final class Modrinth {
    private static final int MAX_FILE = 128 * 1024 * 1024;
    private static final URI HASH_LOOKUP = URI.create("https://api.modrinth.com/v2/version_files");

    record Download(URI url, String file, String hash, String modId) {}
    record Plan(List<Download> downloads, List<String> manual) {}

    @FunctionalInterface
    interface Fetcher {
        void fetch(Download download, Path temp) throws IOException, InterruptedException;
    }

    static Plan find(List<Compatibility.Mod> missing, String minecraft) throws IOException, InterruptedException {
        Map<String, Download> found = new LinkedHashMap<>();
        Map<String, String> roots = new LinkedHashMap<>();
        for (var mod : missing) {
            if (mod.downloadableRoot()) roots.putIfAbsent(mod.hash(), mod.id());
        }
        var hashes = List.copyOf(roots.keySet());
        for (int start = 0; start < hashes.size(); start += 50) {
            if (Thread.interrupted()) throw new InterruptedException();
            var batch = hashes.subList(start, Math.min(start + 50, hashes.size()));
            var versions = lookup(batch);
            for (String hash : batch) {
                var version = versions.getAsJsonObject(hash);
                Download download = version == null ? null : select(version, hash, minecraft, roots.get(hash));
                if (download != null) found.put(hash, download);
            }
        }
        var manual = new ArrayList<String>();
        for (var mod : missing) {
            if (!found.containsKey(mod.downloadHash())) manual.add(mod.label());
        }
        return new Plan(List.copyOf(found.values()), List.copyOf(manual));
    }

    private static JsonObject lookup(List<String> hashes) throws IOException {
        var connection = request(HASH_LOOKUP);
        try {
            byte[] data = new Gson().toJson(Map.of("hashes", hashes, "algorithm", "sha512")).getBytes(StandardCharsets.UTF_8);
            connection.setRequestMethod("POST");
            connection.setDoOutput(true);
            connection.setRequestProperty("Content-Type", "application/json");
            connection.setFixedLengthStreamingMode(data.length);
            try (var output = connection.getOutputStream()) { output.write(data); }
            int status = connection.getResponseCode();
            if (status != 200) throw new IOException("Modrinth lookup failed (HTTP " + status + "). Try again later.");
            try (var input = connection.getInputStream()) {
                byte[] body = input.readNBytes(4 * 1024 * 1024 + 1);
                if (body.length > 4 * 1024 * 1024) throw new IOException("Modrinth sent too much version information.");
                return JsonParser.parseString(new String(body, StandardCharsets.UTF_8)).getAsJsonObject();
            }
        } catch (RuntimeException error) {
            throw new IOException("Modrinth returned unreadable version information.", error);
        } finally {
            connection.disconnect();
        }
    }

    private static Download select(JsonObject version, String hash, String minecraft, String id) throws IOException {
        try {
            if (!contains(version, "loaders", "fabric") || !contains(version, "game_versions", minecraft)) return null;
            var environment = version.get("environment");
            if (environment != null && !environment.isJsonNull()
                    && (environment.getAsString().equals("client_only") || environment.getAsString().equals("server_only"))) {
                return null;
            }
            for (var entry : version.getAsJsonArray("files")) {
                var file = entry.getAsJsonObject();
                if (!hash.equals(file.getAsJsonObject("hashes").get("sha512").getAsString())) continue;
                URI cdn = URI.create(file.get("url").getAsString());
                String name = file.get("filename").getAsString();
                if (isDownload(cdn) && safeFilename(name)) {
                    return new Download(cdn, name, hash, id);
                }
            }
            return null;
        } catch (RuntimeException error) {
            throw new IOException("Modrinth returned unreadable version information.", error);
        }
    }

    private static boolean contains(JsonObject object, String array, String value) {
        for (var item : object.getAsJsonArray(array)) if (value.equals(item.getAsString())) return true;
        return false;
    }

    static boolean isDownload(URI uri) {
        return "https".equals(uri.getScheme()) && "cdn.modrinth.com".equals(uri.getHost())
                && uri.getPort() == -1 && uri.getUserInfo() == null && uri.getFragment() == null
                && uri.getPath().startsWith("/data/");
    }

    static boolean safeFilename(String name) {
        if (name.length() <= 4 || name.length() > 184 || !name.endsWith(".jar") || name.startsWith(".")
                || name.codePoints().anyMatch(character -> Character.isISOControl(character)
                || "<>:\"/\\|?*".indexOf(character) >= 0)) return false;
        String stem = name.substring(0, name.indexOf('.')).stripTrailing().toUpperCase(Locale.ROOT);
        return !stem.matches("CON|PRN|AUX|NUL|(?:COM|LPT)[1-9¹²³]");
    }

    private static HttpURLConnection request(URI url) throws IOException {
        var connection = (HttpURLConnection) url.toURL().openConnection();
        connection.setInstanceFollowRedirects(false);
        connection.setConnectTimeout(10_000);
        connection.setReadTimeout(15_000);
        connection.setRequestProperty("User-Agent", "EnderLink/0.4.1 (Minecraft Fabric mod)");
        return connection;
    }

    static List<String> install(Plan plan, Path gameDir) throws IOException, InterruptedException {
        return install(plan, gameDir, Modrinth::fetch);
    }

    static List<String> install(Plan plan, Path gameDir, Fetcher fetcher) throws IOException, InterruptedException {
        Path mods = gameDir.resolve("mods");
        Files.createDirectories(mods);
        if (Files.isSymbolicLink(mods)) throw new IOException("The mods folder is a symbolic link. Install the files manually.");
        var ids = new HashSet<String>();
        var failures = new ArrayList<String>();
        var existing = Compatibility.installedHashes(gameDir,
                plan.downloads.stream().map(Download::hash).collect(Collectors.toSet()));
        for (Download download : plan.downloads) {
            if (existing.contains(download.hash)) continue;
            try {
                installFile(download, mods, ids, fetcher);
            } catch (IOException error) {
                failures.add(download.file + " — " + error.getMessage());
                org.slf4j.LoggerFactory.getLogger("EnderLink").warn("Could not install {} in {}",
                        download.file, mods, error);
            }
        }
        return List.copyOf(failures);
    }

    private static void installFile(Download download, Path mods, HashSet<String> ids, Fetcher fetcher)
            throws IOException, InterruptedException {
        if (!isDownload(download.url) || !safeFilename(download.file)) {
            throw new IOException("Modrinth supplied an unsupported download address or filename.");
        }
        Path target = mods.resolve(download.file);
        if (Files.exists(target, LinkOption.NOFOLLOW_LINKS)) {
            if (Files.isRegularFile(target, LinkOption.NOFOLLOW_LINKS)
                    && download.hash.equals(Compatibility.sha512(target))) return;
            throw new IOException("A different file with this name already exists. Match the host's file manually.");
        }
        if (FabricLoader.getInstance().isModLoaded(download.modId) || ids.contains(download.modId)) {
            throw new IOException("This would duplicate the mod " + download.modId + ". Match the host's file manually.");
        }
        Path temp = Files.createTempFile(mods, ".enderlink-", ".part");
        try {
            fetcher.fetch(download, temp);
            if (!download.hash.equals(Compatibility.sha512(temp))) {
                throw new IOException("The download failed its SHA-512 check.");
            }
            verifyMod(temp, download);
            Files.move(temp, target);
            ids.add(download.modId);
        } catch (IOException | InterruptedException | RuntimeException error) {
            remove(temp, error);
            throw error;
        }
    }

    private static void fetch(Download download, Path temp) throws IOException, InterruptedException {
        var connection = request(download.url);
        try {
            if (connection.getResponseCode() != 200) throw new IOException("Modrinth couldn't serve " + download.file + ".");
            try (var input = connection.getInputStream(); var output = Files.newOutputStream(temp)) {
                int total = 0;
                byte[] buffer = new byte[8192];
                for (int count; (count = input.read(buffer)) != -1;) {
                    if (Thread.interrupted()) throw new InterruptedException();
                    total += count;
                    if (total > MAX_FILE) throw new IOException(download.file + " exceeds the download size limit.");
                    output.write(buffer, 0, count);
                }
            }
        } finally {
            connection.disconnect();
        }
    }

    private static void verifyMod(Path file, Download download) throws IOException {
        try (var jar = new ZipFile(file.toFile())) {
            var metadata = jar.getEntry("fabric.mod.json");
            if (metadata != null) {
                try (var input = jar.getInputStream(metadata)) {
                    byte[] bytes = input.readNBytes(256 * 1024 + 1);
                    if (bytes.length <= 256 * 1024) {
                        var info = JsonParser.parseString(new String(bytes, StandardCharsets.UTF_8)).getAsJsonObject();
                        var environment = info.get("environment");
                        if (environment != null && !"*".equals(environment.getAsString())) {
                            throw new IOException(download.file + " is marked for one side only and was skipped.");
                        }
                        String id = info.get("id").getAsString();
                        if (download.modId.equals(id)) return;
                        throw new IOException(download.file + " doesn't contain the expected mod " + download.modId + ".");
                    }
                }
            }
        } catch (RuntimeException error) {
            throw new IOException(download.file + " doesn't contain readable Fabric mod metadata.", error);
        }
        throw new IOException(download.file + " doesn't contain readable Fabric mod metadata.");
    }

    private static void remove(Path path, Throwable error) {
        try {
            Files.deleteIfExists(path);
        } catch (IOException cleanupError) {
            error.addSuppressed(cleanupError);
        }
    }
}
