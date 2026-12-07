package dev.enderlink.client;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.nio.file.Path;
import java.util.List;

import static org.junit.jupiter.api.Assertions.*;

final class SocialChatTest {
    @TempDir Path directory;

    @Test
    void keepsDraftsSeparateUntilSentOrSessionCleared() {
        var chat = new SocialChat(directory);
        chat.draft(17L, "One draft");
        chat.draft(31L, "Another draft");
        assertEquals("One draft", chat.draft(17L));
        assertEquals("Another draft", chat.draft(31L));
        assertTrue(chat.chat(17L).isEmpty());

        chat.draft(17L, "");
        assertEquals("", chat.draft(17L));
        assertEquals("Another draft", chat.draft(31L));
        chat.clear();
        assertEquals("", chat.draft(31L));
    }

    @Test
    void opensContactsOnlyAfterOpeningChatOrRecordingAnInvite() {
        var chat = new SocialChat(directory);
        assertTrue(chat.contacts().isEmpty());

        chat.openDirect(17, "First friend");
        chat.openDirect(17, "First friend");
        chat.worldActivity(31, "Invited friend", "You sent a world invitation.", true);

        assertEquals(List.of(17L, 31L), chat.contacts().stream().map(SocialChat.Contact::id).toList());
        assertTrue(chat.chat(17).isEmpty());
        assertEquals(List.of(new SocialChat.Line("EnderLink", "You sent a world invitation.", true)), chat.chat(31));
        assertTrue(chat.chat(99).isEmpty());
        assertEquals(2, chat.contacts().size());
    }

    @Test
    void restoresOpenedChatsAndUnsentDraftsOnlyForTheSameSteamAccount() {
        var before = new SocialChat(directory);
        before.beginSession(123);
        before.openDirect(17L, "First friend");
        before.draft(17L, "Draft with an emoji 🚀");
        before.worldActivity(31L, "Second friend", "You sent a world invitation.", true);
        before.flush();

        var after = new SocialChat(directory);
        after.beginSession(456);
        assertTrue(after.contacts().isEmpty());
        assertTrue(after.draft(17L).isEmpty());
        after.beginSession(123);
        assertEquals(List.of(17L, 31L), after.contacts().stream().map(SocialChat.Contact::id).toList());
        assertEquals("Draft with an emoji 🚀", after.draft(17L));
        assertTrue(after.chat(31L).isEmpty());

        after.draft(17L, "");
        after.flush();
        var restarted = new SocialChat(directory);
        restarted.beginSession(123);
        assertTrue(restarted.draft(17L).isEmpty());
        assertEquals(2, restarted.contacts().size());
    }
}
