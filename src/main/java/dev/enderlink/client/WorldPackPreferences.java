package dev.enderlink.client;

import java.io.ByteArrayInputStream;
import java.io.IOException;
import java.nio.file.AtomicMoveNotSupportedException;
import java.nio.file.Files;
import java.nio.file.LinkOption;
import java.nio.file.NoSuchFileException;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Properties;

record WorldPackPreferences(boolean enabled, List<Path> selected) {
    private static final String FILE = "enderlink-resource-packs.properties";
    private static final int MAX_BYTES = 32 * 1024;

    WorldPackPreferences { selected = List.copyOf(selected); }

    List<Path> sharedPacks() { return enabled ? selected : List.of(); }

    static WorldPackPreferences load(Path world, List<Path> available) throws IOException {
        byte[] data;
        try (var input = Files.newInputStream(world.resolve(FILE), LinkOption.NOFOLLOW_LINKS)) {
            data = input.readNBytes(MAX_BYTES + 1);
        } catch (NoSuchFileException missing) {
            return new WorldPackPreferences(false, List.of());
        }
        try {
            var properties = new Properties();
            if (data.length > MAX_BYTES) throw new IllegalArgumentException();
            properties.load(new ByteArrayInputStream(data));
            String enabled = properties.getProperty("enabled", "");
            int count = Integer.parseInt(properties.getProperty("count", ""));
            if (!"1".equals(properties.getProperty("version")) || (!"true".equals(enabled) && !"false".equals(enabled))
                    || count < 0 || count > WorldSharing.MAX_PACKS) throw new IllegalArgumentException();
            var known = new HashMap<String, Path>();
            for (Path path : available) known.put(key(world, path), path);
            var selected = new LinkedHashSet<Path>();
            for (int index = 0; index < count; index++) {
                Path path = known.get(properties.getProperty("pack." + index, ""));
                if (path != null) selected.add(path);
            }
            return new WorldPackPreferences(Boolean.parseBoolean(enabled), List.copyOf(selected));
        } catch (IllegalArgumentException malformed) {
            throw new IOException("This world's EnderLink resource pack settings are invalid.", malformed);
        }
    }

    void save(Path world, List<Path> available) throws IOException {
        var recognized = new ArrayList<String>();
        for (Path path : selected) {
            if (available.contains(path)) recognized.add(key(world, path));
        }
        if (recognized.size() > WorldSharing.MAX_PACKS) throw new IOException("Too many resource packs selected.");
        var properties = new Properties();
        properties.setProperty("version", "1");
        properties.setProperty("enabled", Boolean.toString(enabled));
        properties.setProperty("count", Integer.toString(recognized.size()));
        for (int index = 0; index < recognized.size(); index++) {
            properties.setProperty("pack." + index, recognized.get(index));
        }
        Path target = world.resolve(FILE);
        Path temporary = Files.createTempFile(world, "enderlink-resource-packs-", ".tmp");
        try {
            try (var output = Files.newOutputStream(temporary)) {
                properties.store(output, "EnderLink world resource pack preferences");
            }
            try {
                Files.move(temporary, target, StandardCopyOption.ATOMIC_MOVE, StandardCopyOption.REPLACE_EXISTING);
            } catch (AtomicMoveNotSupportedException unsupported) {
                Files.move(temporary, target, StandardCopyOption.REPLACE_EXISTING);
            }
        } finally {
            Files.deleteIfExists(temporary);
        }
    }

    private static String key(Path world, Path pack) {
        return pack.equals(world.resolve("resources.zip")) ? "world" : "pack:" + pack.getFileName();
    }
}
