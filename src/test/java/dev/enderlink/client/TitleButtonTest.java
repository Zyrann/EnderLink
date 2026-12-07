package dev.enderlink.client;

import net.minecraft.client.gui.widget.ButtonWidget;
import net.minecraft.client.gui.widget.ClickableWidget;
import org.junit.jupiter.api.Test;

import java.util.ArrayList;
import java.util.List;

import static org.junit.jupiter.api.Assertions.*;

final class TitleButtonTest {
    @Test
    void showsLabeledActionsTogetherToTheRightInWideWindows() {
        var buttons = titleButtons(960, 500);
        var invoked = new ArrayList<String>();
        var actions = EnderLinkClient.addTitleButtons(buttons, 960, 500,
                () -> invoked.add("host"), () -> invoked.add("friends"));

        assertDocked(actions, 580, 68);
        assertVerticallyCentered(actions, 500);
        ((ButtonWidget) actions.getFirst()).onPress();
        ((ButtonWidget) actions.getLast()).onPress();
        assertEquals(List.of("host", "friends"), invoked);
    }

    @Test
    void usesCompactIconsInSmallWindows() {
        var buttons = titleButtons(427, 240);
        var actions = EnderLinkClient.addTitleButtons(buttons, 427, 240, () -> {}, () -> {});

        assertDocked(actions, 313, 24);
        assertVerticallyCentered(actions, 240);
    }

    @Test
    void keepsBothActionsClearOfLateModWidgets() {
        var buttons = titleButtons(427, 240);
        var actions = EnderLinkClient.addTitleButtons(buttons, 427, 240, () -> {}, () -> {});
        var host = actions.getFirst();
        int originalY = host.getY();
        buttons.add(PartyUi.button("Another mod", host.getX(), originalY, 24, false, () -> {}));

        EnderLinkClient.positionTitleButtons(buttons, actions, 427, 240);

        assertDocked(actions, 313, 24);
        assertTrue(actions.stream().allMatch(button -> button.getY() + button.getHeight() <= originalY
                || button.getY() >= originalY + 20));
    }

    @Test
    void pauseMenuUsesCompactActionsAndMovesAwayFromLateWidgets() {
        var buttons = titleButtons(320, 220);
        var invoked = new ArrayList<String>();
        var actions = EnderLinkClient.addPauseButtons(buttons, 320, 220, () -> invoked.add("host"),
                () -> invoked.add("friends"), () -> invoked.add("world"));
        assertVerticallyCentered(actions, 220);
        var first = actions.getFirst();
        int blockedY = first.getY();
        int blockedX = first.getX();
        buttons.add(PartyUi.button("Another mod", blockedX, blockedY, 24, false, () -> {}));

        EnderLinkClient.positionPauseButtons(buttons, actions, 320, 220);

        assertTrue(actions.stream().allMatch(button -> button.visible && button.getWidth() == 24));
        assertTrue(actions.stream().allMatch(button -> button.getX() == first.getX()));
        assertTrue(actions.stream().noneMatch(button -> button.getX() == blockedX && button.getY() == blockedY));
        actions.forEach(action -> ((ButtonWidget) action).onPress());
        assertEquals(List.of("host", "friends", "world"), invoked);
    }

    @Test
    void pauseMenuOmitsUnavailableWorldActions() {
        var actions = EnderLinkClient.addPauseButtons(new ArrayList<>(), 320, 220, null, () -> {}, null);
        assertEquals(List.of("Friends"), actions.stream().map(button -> button.getMessage().getString()).toList());
        assertVerticallyCentered(actions, 220);
    }

    @Test
    void hostIconLabelFollowsTheCurrentWorldStatus() {
        var actions = EnderLinkClient.addPauseButtons(new ArrayList<>(), 320, 220, () -> {}, () -> {}, null);
        var host = (PartyUi.IconButton) actions.getFirst();
        assertEquals("Host this world", host.getMessage().getString());
        EnderLinkClient.updateHostIcon(host, true);
        assertEquals("Manage hosting", host.getMessage().getString());
        EnderLinkClient.updateHostIcon(host, false);
        assertEquals("Host this world", host.getMessage().getString());
    }

    private static void assertVerticallyCentered(List<ClickableWidget> actions, int height) {
        var last = actions.getLast();
        assertEquals(height / 2, (actions.getFirst().getY() + last.getY() + last.getHeight()) / 2);
    }

    private static void assertDocked(List<ClickableWidget> actions, int mainMenuRight, int expectedWidth) {
        assertEquals(List.of("Host", "Friends"), actions.stream().map(button -> button.getMessage().getString()).toList());
        assertTrue(actions.stream().allMatch(button -> button.visible && button.getX() > mainMenuRight));
        assertTrue(actions.stream().allMatch(button -> button.getWidth() == expectedWidth));
        assertEquals(actions.getFirst().getX(), actions.getLast().getX());
        assertEquals(24, actions.getLast().getY() - actions.getFirst().getY());
    }

    @Test
    void hostPickerFiltersByNameAndSaveFolder() {
        assertTrue(HostWorldScreen.matchesQuery("Our Realm", "New World (2)", "  REALM "));
        assertTrue(HostWorldScreen.matchesQuery("Our Realm", "New World (2)", "(2)"));
        assertTrue(HostWorldScreen.matchesQuery("Our Realm", "New World (2)", ""));
        assertFalse(HostWorldScreen.matchesQuery("Our Realm", "New World (2)", "Nether"));
    }

    @Test
    void centersIconsWithOrWithoutTheirLabels() {
        assertEquals(26, PartyUi.titleIconX(20, 24, 36));
        assertEquals(28, PartyUi.titleIconX(20, 68, 36));
        assertEquals(36, PartyUi.titleIconX(20, 68, 20));
    }

    private static List<ClickableWidget> titleButtons(int width, int height) {
        int x = width / 2 - 100;
        int first = height / 4 + 48;
        var buttons = new ArrayList<ClickableWidget>();
        buttons.add(PartyUi.button("Singleplayer", x, first, 200, false, () -> {}));
        buttons.add(PartyUi.button("Multiplayer", x, first + 24, 200, false, () -> {}));
        buttons.add(PartyUi.button("Realms", x, first + 48, 200, false, () -> {}));
        buttons.add(PartyUi.button("Options", x, first + 84, 98, false, () -> {}));
        buttons.add(PartyUi.button("Quit", x + 102, first + 84, 98, false, () -> {}));
        return buttons;
    }
}
