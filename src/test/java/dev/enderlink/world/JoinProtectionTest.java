package dev.enderlink.world;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Set;

import static org.junit.jupiter.api.Assertions.*;

class JoinProtectionTest {
    @Test
    void savedMembersCanJoinWithoutASeparateInvite(@TempDir Path world) throws IOException {
        JoinProtection.defaults().withSettings(JoinProtection.Mode.MEMBERS_ONLY, Set.of(17L), true).save(world);
        var members = JoinProtection.load(world);
        assertTrue(members.membersOnly());
        assertFalse(members.acceptsRequests());
        assertTrue(members.permits(17, true, false));
        assertFalse(members.permits(17, false, true));
        assertFalse(members.permits(18, true, true));

        members.withSettings(JoinProtection.Mode.MEMBERS_ONLY, Set.of(), true).save(world);
        assertFalse(JoinProtection.load(world).permits(17, true, false));
    }

    @Test
    void beingFriendsDoesNotReplaceHostApproval(@TempDir Path world) throws IOException {
        JoinProtection settings = JoinProtection.load(world);
        assertEquals(JoinProtection.Mode.FRIENDS_ONLY, settings.mode());
        assertFalse(settings.permits(18, true, false));
        assertTrue(settings.permits(18, true, true));
        assertFalse(settings.permits(18, false, true));
        assertTrue(settings.allowOffline());
    }

    @Test
    void explicitRestrictionsAreBoundToTheAuthenticatedSteamAccount() {
        JoinProtection settings = JoinProtection.defaults();
        assertFalse(settings.withSettings(JoinProtection.Mode.FRIENDS_ONLY, Set.of(), false)
                .permits(18, false, true));
        JoinProtection invites = settings.withSettings(JoinProtection.Mode.INVITE_ONLY, Set.of(), false);
        assertFalse(invites.acceptsRequests());
        assertFalse(invites.permits(18, true, false));
        assertTrue(invites.permits(18, true, true));
        JoinProtection whitelist = settings.withSettings(JoinProtection.Mode.STEAM_WHITELIST, Set.of(17L), false);
        assertFalse(whitelist.permits(17, true, false));
        assertTrue(whitelist.permits(17, true, true));
        assertFalse(whitelist.permits(18, true, true));
    }

    @Test
    void savesWorldSettingsWithAHashAndCanClearThePassword(@TempDir Path world) throws IOException {
        JoinProtection settings = JoinProtection.defaults()
                .withSettings(JoinProtection.Mode.STEAM_WHITELIST, Set.of(76561198012345678L), true)
                .withPassword("correct horse browser staple");
        settings.save(world);
        try (var paths = Files.list(world)) {
            assertFalse(Files.readString(paths.findFirst().orElseThrow()).contains("correct horse browser staple"));
        }
        JoinProtection saved = JoinProtection.load(world);
        assertTrue(saved.allowOffline());
        assertTrue(saved.permits(76561198012345678L, true, true));
        assertFalse(saved.matchesPassword("incorrect"));
        assertTrue(saved.matchesPassword("correct horse browser staple"));
        saved.withPassword("").save(world);
        assertFalse(JoinProtection.load(world).hasPassword());
    }

    @Test
    void migratesOldCodeModeToApprovedSteamFriends(@TempDir Path world) throws IOException {
        Files.writeString(world.resolve("enderlink-join-protection.properties"),
                "version=1\nmode=FRIENDS_AND_CODE\nallowOffline=true\n");
        JoinProtection settings = JoinProtection.load(world);
        assertEquals(JoinProtection.Mode.FRIENDS_ONLY, settings.mode());
        assertFalse(settings.permits(19, true, false));
    }

    @Test
    void corruptSettingsCannotReopenTheWorldWithDefaults(@TempDir Path world) throws IOException {
        JoinProtection.defaults().withPassword("secret").save(world);
        try (var paths = Files.list(world)) {
            Path settings = paths.findFirst().orElseThrow();
            Files.writeString(settings, Files.readString(settings).replaceFirst("passwordHash=[^\\r\\n]+", "passwordHash=broken"));
        }
        assertThrows(IOException.class, () -> JoinProtection.load(world));
    }
}
