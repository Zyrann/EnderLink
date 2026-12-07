package dev.enderlink.client;

import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertEquals;

class SteamPlayerNamesTest {
    @Test
    void removesFormattingControlsAndRosterSeparators() {
        assertEquals("Steam Friend", SteamPlayerNames.clean(" Steam\t\n Friend§\u202e\u2028 "));
        assertEquals("", SteamPlayerNames.clean(null));
    }

    @Test
    void limitsNamesWithoutSplittingSupplementaryCharacters() {
        assertEquals("🎮".repeat(32), SteamPlayerNames.clean("🎮".repeat(33)));
    }
}
