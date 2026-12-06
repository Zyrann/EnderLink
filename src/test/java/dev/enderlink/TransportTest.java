package dev.enderlink;

import dev.enderlink.steam.SteamAppId;
import dev.enderlink.transport.JoinCode;

public final class TransportTest {
    public static void main(String[] args) {
        check(SteamAppId.parse("4294967295") == -1, "Unsigned AppID must preserve its native bits");
        rejects(() -> SteamAppId.parse("0"));
        rejects(() -> SteamAppId.parse("4294967296"));
        rejects(() -> SteamAppId.parse("-1"));
        JoinCode code = new JoinCode(76561198000000000L, 0x1122334455667788L);
        check(code.equals(JoinCode.parse(code.toString())), "Join code round trip");
        rejects(() -> JoinCode.parse("arbitrary text"));
    }

    private static void rejects(Runnable action) {
        try {
            action.run();
        } catch (IllegalArgumentException expected) {
            return;
        }
        throw new AssertionError("Expected invalid input to be rejected");
    }

    private static void check(boolean result, String message) {
        if (!result) throw new AssertionError(message);
    }
}
