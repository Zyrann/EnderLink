package dev.enderlink.world;

import javax.crypto.SecretKeyFactory;
import javax.crypto.spec.PBEKeySpec;
import java.io.ByteArrayInputStream;
import java.io.IOException;
import java.nio.file.AtomicMoveNotSupportedException;
import java.nio.file.Files;
import java.nio.file.NoSuchFileException;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.security.GeneralSecurityException;
import java.security.MessageDigest;
import java.security.SecureRandom;
import java.util.Arrays;
import java.util.Base64;
import java.util.HashSet;
import java.util.Objects;
import java.util.Properties;
import java.util.Set;
import java.util.stream.Collectors;

public final class JoinProtection {
    public enum Mode { FRIENDS_ONLY, INVITE_ONLY, STEAM_WHITELIST, MEMBERS_ONLY }

    public static final int MAX_PASSWORD_LENGTH = 64;
    public static final int MAX_WHITELIST_SIZE = 64;
    private static final int MAX_FILE_BYTES = 8 * 1024;
    private static final int SALT_BYTES = 16;
    private static final int HASH_BYTES = 32;
    private static final int PASSWORD_ROUNDS = 600_000;
    private static final String FILE = "enderlink-join-protection.properties";

    private final Mode mode;
    private final Set<Long> whitelist;
    private final boolean allowOffline;
    private final byte[] salt;
    private final byte[] passwordHash;

    private JoinProtection(Mode mode, Set<Long> whitelist, boolean allowOffline, byte[] salt, byte[] passwordHash) {
        this.mode = Objects.requireNonNull(mode);
        if (whitelist.size() > MAX_WHITELIST_SIZE || whitelist.contains(0L)) {
            throw new IllegalArgumentException("Invalid Steam whitelist.");
        }
        this.whitelist = Set.copyOf(whitelist);
        this.allowOffline = allowOffline;
        this.salt = salt;
        this.passwordHash = passwordHash;
    }

    public static JoinProtection defaults() {
        return new JoinProtection(Mode.FRIENDS_ONLY, Set.of(), true, null, null);
    }

    public Mode mode() { return mode; }
    public Set<Long> whitelist() { return whitelist; }
    public boolean allowOffline() { return allowOffline; }
    public boolean hasPassword() { return passwordHash != null; }

    public JoinProtection withSettings(Mode mode, Set<Long> whitelist, boolean allowOffline) {
        return new JoinProtection(mode, whitelist, allowOffline, salt, passwordHash);
    }

    public JoinProtection withPassword(String password) {
        if (password.isEmpty()) return new JoinProtection(mode, whitelist, allowOffline, null, null);
        if (password.length() > MAX_PASSWORD_LENGTH) throw new IllegalArgumentException("The password is too long.");
        byte[] newSalt = new byte[SALT_BYTES];
        new SecureRandom().nextBytes(newSalt);
        return new JoinProtection(mode, whitelist, allowOffline, newSalt, derive(password, newSalt));
    }

    public boolean acceptsRequests() { return mode == Mode.FRIENDS_ONLY || mode == Mode.STEAM_WHITELIST; }
    public boolean membersOnly() { return mode == Mode.MEMBERS_ONLY; }

    public boolean eligible(long peer, boolean friend) {
        return peer != 0 && friend && ((mode != Mode.STEAM_WHITELIST && !membersOnly()) || whitelist.contains(peer));
    }

    public boolean permits(long peer, boolean friend, boolean approved) {
        return (membersOnly() || approved) && eligible(peer, friend);
    }

    public boolean matchesPassword(String password) {
        return !hasPassword() || !password.isEmpty() && password.length() <= MAX_PASSWORD_LENGTH
                && MessageDigest.isEqual(passwordHash, derive(password, salt));
    }

    private static byte[] derive(String password, byte[] salt) {
        char[] characters = password.toCharArray();
        var spec = new PBEKeySpec(characters, salt, PASSWORD_ROUNDS, HASH_BYTES * Byte.SIZE);
        Arrays.fill(characters, '\0');
        try {
            return SecretKeyFactory.getInstance("PBKDF2WithHmacSHA256").generateSecret(spec).getEncoded();
        } catch (GeneralSecurityException error) {
            throw new IllegalStateException("Password hashing is unavailable.", error);
        } finally {
            spec.clearPassword();
        }
    }

    public static JoinProtection load(Path world) throws IOException {
        var properties = new Properties();
        try (var input = Files.newInputStream(world.resolve(FILE))) {
            byte[] bytes = input.readNBytes(MAX_FILE_BYTES + 1);
            if (bytes.length > MAX_FILE_BYTES) throw new IOException("The EnderLink join protection file is too large.");
            properties.load(new ByteArrayInputStream(bytes));
            if (!"1".equals(properties.getProperty("version"))) throw new IllegalArgumentException();
            String savedMode = properties.getProperty("mode", "");
            Mode mode = savedMode.equals("FRIENDS_AND_CODE") ? Mode.FRIENDS_ONLY : Mode.valueOf(savedMode);
            String offline = properties.getProperty("allowOffline", "");
            if (!offline.equals("true") && !offline.equals("false")) throw new IllegalArgumentException();
            Set<Long> whitelist = new HashSet<>();
            String peers = properties.getProperty("whitelist", "");
            if (!peers.isEmpty()) {
                for (String id : peers.split(",", -1)) whitelist.add(Long.parseUnsignedLong(id));
            }
            String saltText = properties.getProperty("passwordSalt");
            String hashText = properties.getProperty("passwordHash");
            if (saltText == null && hashText == null) {
                return new JoinProtection(mode, whitelist, Boolean.parseBoolean(offline), null, null);
            }
            if (saltText == null || hashText == null) throw new IllegalArgumentException();
            var decoder = Base64.getDecoder();
            byte[] salt = decoder.decode(saltText);
            byte[] hash = decoder.decode(hashText);
            if (salt.length != SALT_BYTES || hash.length != HASH_BYTES) throw new IllegalArgumentException();
            return new JoinProtection(mode, whitelist, Boolean.parseBoolean(offline), salt, hash);
        } catch (NoSuchFileException missing) {
            return defaults();
        } catch (IllegalArgumentException invalid) {
            throw new IOException("This world's EnderLink join protection file is invalid.");
        }
    }

    public void save(Path world) throws IOException {
        var properties = new Properties();
        properties.setProperty("version", "1");
        properties.setProperty("mode", mode.name());
        properties.setProperty("allowOffline", Boolean.toString(allowOffline));
        properties.setProperty("whitelist", whitelist.stream().map(Long::toUnsignedString).sorted().collect(Collectors.joining(",")));
        if (hasPassword()) {
            var encoder = Base64.getEncoder();
            properties.setProperty("passwordSalt", encoder.encodeToString(salt));
            properties.setProperty("passwordHash", encoder.encodeToString(passwordHash));
        }
        Path target = world.resolve(FILE);
        Path temporary = Files.createTempFile(world, "enderlink-join-protection-", ".tmp");
        try {
            try (var output = Files.newOutputStream(temporary)) {
                properties.store(output, "EnderLink world join protection");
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
}
