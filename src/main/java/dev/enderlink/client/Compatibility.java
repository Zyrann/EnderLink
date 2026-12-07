package dev.enderlink.client;

import net.fabricmc.loader.api.FabricLoader;
import net.fabricmc.loader.api.ModContainer;
import net.fabricmc.loader.api.metadata.ModEnvironment;
import net.fabricmc.loader.api.metadata.ModOrigin;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.security.DigestInputStream;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashMap;
import java.util.HashSet;
import java.util.HexFormat;
import java.util.List;
import java.util.Map;
import java.util.Set;

final class Compatibility {
    private static final Set<String> BUILTINS = Set.of("minecraft", "java", "fabricloader", "mixinextras", "enderlink");

    record Mod(String id, String version, String hash, String downloadHash) {
        Mod(String id, String version, String hash) { this(id, version, hash, hash); }

        Mod {
            if (!validId(id) || !valid(version)
                    || !validHash(hash) || !validHash(downloadHash)) {
                throw new IllegalArgumentException("Invalid mod information.");
            }
        }

        String label() { return id + " " + version; }

        boolean downloadableRoot() { return !hash.isEmpty() && hash.equals(downloadHash); }

        String matchOnDisk(Set<String> hashes) {
            if (hashes.contains(hash)) return hash;
            return hashes.contains(downloadHash) ? downloadHash : "";
        }
    }

    record Manifest(String minecraft, String loader, String loaderVersion, String enderlink,
                    List<Mod> mods, Set<String> clientRegistryMods, String enderlinkHash) {
        Manifest(String minecraft, String loader, String loaderVersion, String enderlink, List<Mod> mods) {
            this(minecraft, loader, loaderVersion, enderlink, mods, Set.of(), "");
        }

        Manifest(String minecraft, String loader, String loaderVersion, String enderlink,
                 List<Mod> mods, Set<String> clientRegistryMods) {
            this(minecraft, loader, loaderVersion, enderlink, mods, clientRegistryMods, "");
        }

        Manifest {
            if (!valid(minecraft) || !valid(loader) || !valid(loaderVersion) || !valid(enderlink)
                    || mods == null || mods.size() > 1500) throw new IllegalArgumentException("Invalid mod list.");
            mods = List.copyOf(mods);
            index(mods);
            if (clientRegistryMods == null) clientRegistryMods = Set.of();
            if (clientRegistryMods.size() > 1500 || clientRegistryMods.stream().anyMatch(id -> !validId(id))) {
                throw new IllegalArgumentException("Invalid client registry mod list.");
            }
            clientRegistryMods = Set.copyOf(clientRegistryMods);
            if (enderlinkHash == null) enderlinkHash = "";
            if (!validHash(enderlinkHash)) throw new IllegalArgumentException("Invalid EnderLink JAR hash.");
        }

        Result compare(Manifest guest) {
            if (!minecraft.equals(guest.minecraft)) {
                return Result.reject("Host is on " + minecraft + ", you're on " + guest.minecraft + ".");
            }
            if (!loader.equals(guest.loader) || !loader.equals("Fabric")) {
                return Result.reject("This server needs Fabric. Install it and try again.");
            }
            if (!enderlink.equals(guest.enderlink)) {
                return Result.reject("Host uses EnderLink " + enderlink + ", you're on " + guest.enderlink
                        + ". Use the same EnderLink version as the host.");
            }
            if (!enderlinkHash.equals(guest.enderlinkHash)) {
                return Result.reject("The host and guest have different EnderLink JAR hashes. Install the same EnderLink JAR on both computers.");
            }
            Map<String, Mod> actual = index(guest.mods);
            var missingClientRegistryMods = clientRegistryMods.stream().filter(id -> !actual.containsKey(id)).sorted().toList();
            if (!missingClientRegistryMods.isEmpty()) {
                return Result.reject("The host's client-only mods add synced entries your game is missing: "
                        + String.join(", ", missingClientRegistryMods)
                        + ". Ask the host to disable these mods, restart Minecraft, and reopen sharing.");
            }
            var missing = new ArrayList<Mod>();
            var different = new ArrayList<Conflict>();
            for (Mod required : mods) {
                Mod installed = actual.get(required.id);
                if (installed == null) missing.add(required);
                else if (!required.version.equals(installed.version)
                        || (!required.hash.isEmpty() && !required.hash.equals(installed.hash))) {
                    different.add(new Conflict(required, installed));
                }
            }
            // Installing or replacing the outer JAR also supplies its bundled modules.
            var affectedArchives = new HashSet<String>();
            for (Mod mod : missing) {
                if (mod.downloadableRoot()) affectedArchives.add(mod.hash);
            }
            for (Conflict conflict : different) {
                if (conflict.required.downloadableRoot()) affectedArchives.add(conflict.required.hash);
            }
            missing.removeIf(mod -> coveredByArchive(mod, affectedArchives));
            different.removeIf(conflict -> coveredByArchive(conflict.required, affectedArchives));
            return new Result(null, List.copyOf(missing), List.copyOf(different));
        }
    }

    private static boolean coveredByArchive(Mod mod, Set<String> affectedArchives) {
        return !mod.downloadableRoot() && affectedArchives.contains(mod.downloadHash);
    }

    record Conflict(Mod required, Mod installed) {
        String label() {
            return required.label() + (required.version.equals(installed.version)
                    ? " (installed file differs)"
                    : " (installed " + installed.version + ")");
        }
    }

    record DiskReview(Result remaining, int verifiedFiles) {}

    record Result(String problem, List<Mod> missing, List<Conflict> different) {
        static Result reject(String problem) { return new Result(problem, List.of(), List.of()); }
        boolean ok() { return problem == null && missing.isEmpty() && different.isEmpty(); }
        String message() {
            if (problem != null) return problem;
            var messages = new ArrayList<String>();
            if (!missing.isEmpty()) messages.add("Missing mods: " + String.join(", ", missing.stream().map(Mod::label).toList()));
            if (!different.isEmpty()) messages.add("Use the host's exact files for: " + String.join(", ",
                    different.stream().map(conflict -> conflict.required.label()).toList()));
            return String.join(". ", messages);
        }

        DiskReview verifyOnDisk(Path gameDir) throws IOException {
            var relevant = new HashSet<String>();
            for (Mod mod : missing) addHashes(relevant, mod);
            for (Conflict conflict : different) {
                addHashes(relevant, conflict.required);
                addHashes(relevant, conflict.installed);
            }
            Set<String> available = installedHashes(gameDir, relevant);
            var verified = new HashSet<String>();
            var stillMissing = new ArrayList<Mod>();
            var stillDifferent = new ArrayList<Conflict>();
            for (Mod mod : missing) {
                String match = mod.matchOnDisk(available);
                if (match.isEmpty()) stillMissing.add(mod);
                else verified.add(match);
            }
            for (Conflict conflict : different) {
                String match = conflict.required.matchOnDisk(available);
                if (match.isEmpty() || !conflict.installed.matchOnDisk(available).isEmpty()) {
                    stillDifferent.add(conflict);
                } else {
                    verified.add(match);
                }
            }
            return new DiskReview(new Result(problem, List.copyOf(stillMissing), List.copyOf(stillDifferent)), verified.size());
        }
    }

    private static void addHashes(Set<String> hashes, Mod mod) {
        if (!mod.hash.isEmpty()) hashes.add(mod.hash);
        if (!mod.downloadHash.isEmpty()) hashes.add(mod.downloadHash);
    }

    static Set<String> installedHashes(Path gameDir, Set<String> desired) throws IOException {
        Path mods = gameDir.resolve("mods");
        if (desired.isEmpty() || !Files.isDirectory(mods)) return Set.of();
        var found = new HashSet<String>();
        try (var files = Files.newDirectoryStream(mods, "*.jar")) {
            for (Path file : files) {
                String name = file.getFileName().toString();
                if (name.startsWith(".") || !name.endsWith(".jar") || !Files.isRegularFile(file) || Files.isHidden(file)) continue;
                String hash = sha512(file);
                if (desired.contains(hash)) found.add(hash);
                if (found.size() == desired.size()) break;
            }
        }
        return found;
    }

    static Manifest capture(boolean hosting) throws IOException {
        return capture(hosting, Set.of(), Set.of());
    }

    static Manifest capture(boolean hosting, Set<String> requiredRoots, Set<String> clientRegistryMods) throws IOException {
        var fabric = FabricLoader.getInstance();
        var hashes = new HashMap<Path, String>();
        var mods = new ArrayList<Mod>();
        for (ModContainer container : fabric.getAllMods()) {
            var metadata = container.getMetadata();
            // A nested mod's installable artifact is its outer JAR and is looked up by that file hash.
            ModContainer outer = sharedRoot(container, hosting);
            if (outer == null || (hosting && !requiredRoots.contains(outer.getMetadata().getId()))) continue;
            String download = artifactHash(outer, hashes);
            String hash = container == outer ? download : artifactHash(container, hashes);
            mods.add(new Mod(metadata.getId(), metadata.getVersion().getFriendlyString(), hash, download));
        }
        mods.sort(Comparator.comparing(Mod::id));
        String jarHash = artifactHash(fabric.getModContainer("enderlink").orElseThrow(), hashes);
        if (jarHash.isEmpty() && !fabric.isDevelopmentEnvironment()) {
            throw new IOException("EnderLink couldn't verify its installed JAR. Reinstall the packaged EnderLink mod.");
        }
        return new Manifest(version(fabric, "minecraft"), "Fabric", version(fabric, "fabricloader"),
                version(fabric, "enderlink"), mods, clientRegistryMods, jarHash);
    }

    static ModContainer sharedRoot(ModContainer mod, boolean hosting) {
        for (ModContainer current = mod;;) {
            var metadata = current.getMetadata();
            if (BUILTINS.contains(metadata.getId()) || metadata.getEnvironment() == ModEnvironment.SERVER
                    || (hosting && metadata.getEnvironment() == ModEnvironment.CLIENT)) return null;
            var parent = current.getContainingMod();
            if (parent.isEmpty()) return current;
            current = parent.orElseThrow();
        }
    }

    private static String artifactHash(ModContainer container, Map<Path, String> hashes) throws IOException {
        var origin = container.getOrigin();
        Path path = switch (origin.getKind()) {
            case PATH -> origin.getPaths().size() == 1 ? origin.getPaths().getFirst() : null;
            case NESTED -> container.getContainingMod().flatMap(parent ->
                    parent.findPath(origin.getParentSubLocation())).orElse(null);
            default -> null;
        };
        if (path == null || !Files.isRegularFile(path) || !path.getFileName().toString().endsWith(".jar")) return "";
        String hash = hashes.get(path);
        if (hash == null) {
            hash = sha512(path);
            hashes.put(path, hash);
        }
        return hash;
    }

    static String sha512(Path path) throws IOException {
        MessageDigest digest;
        try {
            digest = MessageDigest.getInstance("SHA-512");
        } catch (NoSuchAlgorithmException error) {
            throw new IllegalStateException(error);
        }
        try (var input = new DigestInputStream(Files.newInputStream(path), digest)) {
            input.transferTo(java.io.OutputStream.nullOutputStream());
        }
        return HexFormat.of().formatHex(digest.digest());
    }

    private static String version(FabricLoader fabric, String id) {
        return fabric.getModContainer(id).orElseThrow().getMetadata().getVersion().getFriendlyString();
    }

    private static Map<String, Mod> index(List<Mod> mods) {
        var result = new HashMap<String, Mod>();
        for (Mod mod : mods) {
            if (result.putIfAbsent(mod.id, mod) != null) throw new IllegalArgumentException("Duplicate mod information.");
        }
        return result;
    }

    private static boolean valid(String value) {
        return value != null && !value.isBlank() && value.length() <= 160
                && value.chars().noneMatch(Character::isISOControl);
    }

    private static boolean validId(String id) {
        return id != null && id.matches("[a-z][a-z0-9_-]{0,63}");
    }

    private static boolean validHash(String hash) {
        return hash != null && (hash.isEmpty() || hash.matches("[a-f0-9]{128}"));
    }
}
