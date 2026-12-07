package dev.enderlink.client;

import com.google.gson.Gson;
import com.google.gson.JsonParseException;
import dev.enderlink.steam.DirectMessage;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.AtomicMoveNotSupportedException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.util.Arrays;
import java.util.List;

final class ChatDraftStore {
    private static final Gson JSON = new Gson();
    private static final int MAX_BYTES = 256 * 1024;
    private final Path directory;

    record Entry(long peer, String name, String draft) {}

    ChatDraftStore(Path directory) { this.directory = directory; }

    List<Entry> load(long account) throws IOException {
        Path file = file(account);
        if (!Files.exists(file)) return List.of();
        try (var input = Files.newInputStream(file)) {
            byte[] bytes = input.readNBytes(MAX_BYTES + 1);
            if (bytes.length > MAX_BYTES) throw new IOException("The saved chat file is too large.");
            var entries = JSON.fromJson(new String(bytes, StandardCharsets.UTF_8), Entry[].class);
            if (entries == null) throw new IOException("The saved chat file is missing its entries.");
            return Arrays.stream(entries).filter(ChatDraftStore::valid).limit(SocialChat.MAX_DIRECT_CHATS).toList();
        } catch (JsonParseException error) {
            throw new IOException("The saved chat file could not be read.");
        }
    }

    void save(long account, List<Entry> entries) throws IOException {
        Files.createDirectories(directory);
        Path temporary = Files.createTempFile(directory, "drafts-", ".tmp");
        try {
            Files.writeString(temporary, JSON.toJson(entries), StandardCharsets.UTF_8);
            Path target = file(account);
            try {
                Files.move(temporary, target, StandardCopyOption.ATOMIC_MOVE, StandardCopyOption.REPLACE_EXISTING);
            } catch (AtomicMoveNotSupportedException error) {
                Files.move(temporary, target, StandardCopyOption.REPLACE_EXISTING);
            }
        } finally {
            Files.deleteIfExists(temporary);
        }
    }

    private Path file(long account) { return directory.resolve(Long.toUnsignedString(account) + ".json"); }

    private static boolean valid(Entry entry) {
        return entry != null && entry.peer() != 0 && entry.name() != null && !entry.name().isBlank()
                && entry.name().length() <= 128 && entry.draft() != null
                && (entry.draft().isBlank() || DirectMessage.valid(entry.draft(), DirectMessage.MAX_LENGTH))
                && entry.draft().length() <= DirectMessage.MAX_LENGTH;
    }
}
