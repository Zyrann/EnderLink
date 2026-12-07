package dev.enderlink.world;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.NoSuchFileException;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.UUID;
import java.util.regex.Pattern;

/** The player identities for one open world. */
public final class WorldIdentities {
    private static final String FORMAT_HEADER = "EnderLink world identities v1";
    private static final Pattern PLAYER_NAME = Pattern.compile("[A-Za-z0-9_]{3,16}");

    private final Path file;
    private final Map<Long, Identity> identities;

    private WorldIdentities(Path file, Map<Long, Identity> identities) {
        this.file = file;
        this.identities = identities;
    }

    public record Identity(long steamId, UUID uuid, String name) {
        public UUID internalId() { return steamUuid(steamId); }
    }

    public static WorldIdentities open(Path world) throws IOException {
        Path file = world.resolve("enderlink").resolve("identities.tsv");
        var identities = new LinkedHashMap<Long, Identity>();
        try (var reader = Files.newBufferedReader(file)) {
            if (!FORMAT_HEADER.equals(reader.readLine())) {
                throw new IOException("Invalid EnderLink identity store header in " + file);
            }
            int lineNumber = 1;
            for (String line; (line = reader.readLine()) != null; ) {
                lineNumber++;
                try {
                    Identity identity = parseIdentity(line);
                    if (identities.containsKey(identity.steamId())) {
                        throw new IllegalArgumentException("Duplicate Steam player identity.");
                    }
                    requireAvailable(identities, identity);
                    identities.put(identity.steamId(), identity);
                } catch (IllegalArgumentException e) {
                    throw new IOException("Invalid EnderLink identity at " + file + " line " + lineNumber
                            + ": " + e.getMessage(), e);
                }
            }
        } catch (NoSuchFileException e) {
            // First use of this world. Create the store when an identity is claimed.
        }
        return new WorldIdentities(file, identities);
    }

    public static UUID steamUuid(long steamId) {
        return UUID.nameUUIDFromBytes(("EnderLink:Steam:" + Long.toUnsignedString(steamId))
                .getBytes(StandardCharsets.UTF_8));
    }

    public static boolean isValidName(String name) {
        return name != null && PLAYER_NAME.matcher(name).matches();
    }

    public synchronized Identity find(long steamId) {
        return identities.get(steamId);
    }

    public synchronized Identity claim(long steamId, String desiredName, UUID existingHostUuid) throws IOException {
        Identity current = identities.get(steamId);
        if (current != null) {
            return current;
        }
        UUID uuid = existingHostUuid == null ? steamUuid(steamId) : existingHostUuid;
        return save(new Identity(steamId, uuid, desiredName));
    }

    private Identity save(Identity identity) throws IOException {
        requireAvailable(identities, identity);
        var updated = new LinkedHashMap<>(identities);
        updated.put(identity.steamId(), identity);
        Path directory = Files.createDirectories(file.getParent());
        Path temporary = Files.createTempFile(directory, "identities-", ".tmp");
        try {
            try (var writer = Files.newBufferedWriter(temporary)) {
                writer.write(FORMAT_HEADER);
                writer.newLine();
                for (Identity entry : updated.values()) {
                    writer.write(Long.toUnsignedString(entry.steamId()));
                    writer.write('\t');
                    writer.write(entry.uuid().toString());
                    writer.write('\t');
                    writer.write(entry.name());
                    writer.newLine();
                }
            }
            Files.move(temporary, file, StandardCopyOption.ATOMIC_MOVE, StandardCopyOption.REPLACE_EXISTING);
        } catch (IOException e) {
            try {
                Files.deleteIfExists(temporary);
            } catch (IOException cleanupFailure) {
                e.addSuppressed(cleanupFailure);
            }
            throw e;
        }
        identities.put(identity.steamId(), identity);
        return identity;
    }

    private static Identity parseIdentity(String line) {
        String[] fields = line.split("\t", -1);
        if (fields.length != 3) {
            throw new IllegalArgumentException("Expected a Steam ID, UUID, and Minecraft name.");
        }
        long steamId = Long.parseUnsignedLong(fields[0]);
        UUID uuid = UUID.fromString(fields[1]);
        if (!Long.toUnsignedString(steamId).equals(fields[0]) || !uuid.toString().equalsIgnoreCase(fields[1])) {
            throw new IllegalArgumentException("Invalid Steam ID or UUID format.");
        }
        return new Identity(steamId, uuid, fields[2]);
    }

    private static void requireAvailable(Map<Long, Identity> identities, Identity identity) {
        if (identity.steamId() == 0) {
            throw new IllegalArgumentException("Missing Steam player identity.");
        }
        if (!isValidName(identity.name())) {
            throw new IllegalArgumentException("Minecraft names must be 3–16 characters using letters, numbers, or underscores.");
        }
        for (Identity existing : identities.values()) {
            if (existing.steamId() == identity.steamId()) {
                continue;
            }
            if (existing.name().equalsIgnoreCase(identity.name())) {
                throw new IllegalArgumentException("The Minecraft name " + identity.name() + " is already used in this world.");
            }
            if (existing.uuid().equals(identity.uuid())) {
                throw new IllegalArgumentException("This player UUID is already assigned in this world.");
            }
        }
    }
}
