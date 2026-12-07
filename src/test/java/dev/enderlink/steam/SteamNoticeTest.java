package dev.enderlink.steam;

import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.*;

final class SteamNoticeTest {
    @Test
    void recognizesInvitesRequestsAndReplies() {
        for (var notice : SteamService.NoticeKind.values()) {
            assertSame(notice, SteamSocial.decode(SteamSocial.encode(notice)));
        }
        assertSame(SteamService.NoticeKind.INVITE, SteamSocial.decode(new byte[] {'E', 'L', 'I', 1}));
        assertNull(SteamSocial.decode(new byte[] {'E', 'L', 'I', 5}));
        assertNull(SteamSocial.decode(new byte[] {'E', 'L'}));
    }
}
