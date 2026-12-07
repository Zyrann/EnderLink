package dev.enderlink.client;

import dev.enderlink.steam.DirectMessage;
import dev.enderlink.steam.GroupPacket;
import dev.enderlink.steam.SteamService;
import net.minecraft.client.gui.DrawContext;
import net.minecraft.client.gui.screen.Screen;
import net.minecraft.client.gui.widget.AlwaysSelectedEntryListWidget;
import net.minecraft.client.gui.widget.ButtonWidget;
import net.minecraft.client.gui.widget.TextFieldWidget;
import net.minecraft.text.Text;

import java.util.LinkedHashSet;
import java.util.List;
import java.util.Set;
import java.util.function.Consumer;

final class MakeGroupScreen extends PartyScreen {
    private final Screen back;
    private final EnderLinkClient link;
    private final Consumer<SocialChat.Group> completed;
    private final Set<Long> selected = new LinkedHashSet<>();
    private TextFieldWidget name;
    private ButtonWidget create;
    private FriendPicker picker;
    private String status = "";
    private int left, top, panelWidth, panelHeight;

    MakeGroupScreen(Screen back, EnderLinkClient link, Consumer<SocialChat.Group> completed) {
        super(Text.literal("Make Group"));
        this.back = back;
        this.link = link;
        this.completed = completed;
    }

    @Override
    protected void init() {
        panelWidth = Math.min(330, width - 24);
        panelHeight = Math.min(268, height - 20);
        left = (width - panelWidth) / 2;
        top = (height - panelHeight) / 2;
        setPanelBounds(left, top, panelWidth, panelHeight);
        String draft = name == null ? "" : name.getText();
        name = addDrawableChild(new TextFieldWidget(textRenderer, left + 14, top + 34, panelWidth - 28, 20,
                Text.literal("Group name")));
        name.setPlaceholder(PartyUi.socialText("Group name"));
        name.setEditableColor(PartyUi.ACCENT);
        name.setMaxLength(GroupPacket.MAX_TITLE);
        name.setText(draft);
        picker = addDrawableChild(new FriendPicker());
        int footer = top + panelHeight - 29;
        addDrawableChild(PartyUi.socialButton("Cancel", left + 14, footer, 62, false, this::close));
        create = addDrawableChild(PartyUi.socialButton("Create group", left + panelWidth - 106, footer, 92, true, this::create));
        name.setChangedListener(ignored -> update());
        tick();
    }

    @Override
    public void tick() {
        var online = link.steam().friends().stream().filter(SteamService.Friend::online).toList();
        picker.updateFriends(online);
        if (selected.removeIf(id -> online.stream().noneMatch(friend -> friend.id() == id))) {
            status = "A selected friend went offline.";
        }
        update();
    }

    private void update() {
        create.active = link.steam().status().ready() && !selected.isEmpty()
                && DirectMessage.valid(name.getText(), GroupPacket.MAX_TITLE);
    }

    private void toggle(long id) {
        if (selected.remove(id)) status = "";
        else if (selected.size() < SocialChat.MAX_GROUP_MEMBERS - 1) {
            selected.add(id);
            status = "";
        } else status = "You can invite up to seven friends.";
        update();
    }

    private void create() {
        var result = link.chat().create(link.steam(), name.getText(), selected, error -> {
            status = error;
            if (back instanceof FriendsScreen screen) screen.showMessage(error);
        });
        if (result != null) completed.accept(result);
    }

    @Override public void close() { client.setScreen(back); }

    @Override
    public void renderBackground(DrawContext context, int mouseX, int mouseY, float delta) {
        super.renderBackground(context, mouseX, mouseY, delta);
        PartyUi.frame(context, left, top, panelWidth, panelHeight);
        context.drawText(textRenderer, getTitle(), left + 14, top + 13, PartyUi.ACCENT, false);
        String selection = status;
        if (selection.isEmpty()) {
            if (!link.steam().status().ready()) selection = "Connect to Steam to invite friends.";
            else if (picker.children().isEmpty()) selection = "No friends are online yet.";
            else if (selected.isEmpty()) selection = "Select friends to invite.";
            else selection = selected.size() + " selected";
        }
        context.drawText(textRenderer, textRenderer.trimToWidth(selection, panelWidth - 28),
                left + 14, top + panelHeight - 42, PartyUi.MUTED, false);
    }

    private final class FriendPicker extends AlwaysSelectedEntryListWidget<FriendEntry> {
        private List<SteamService.Friend> displayed = List.of();

        FriendPicker() {
            super(MakeGroupScreen.this.client, panelWidth - 28, Math.max(1, panelHeight - 109), top + 62, 25);
            setX(left + 14);
            centerListVertically = false;
        }

        void updateFriends(List<SteamService.Friend> online) {
            if (online.equals(displayed)) return;
            displayed = online;
            double scroll = getScrollAmount();
            setFocused(null);
            replaceEntries(online.stream().map(FriendEntry::new).toList());
            setScrollAmount(scroll);
        }

        @Override public int getRowWidth() { return getWidth() - 20; }
        @Override protected int getScrollbarX() { return getX() + getWidth() - 7; }
        @Override protected void drawMenuListBackground(DrawContext context) {}
        @Override protected void drawHeaderAndFooterSeparators(DrawContext context) {}
    }

    private final class FriendEntry extends AlwaysSelectedEntryListWidget.Entry<FriendEntry> {
        private final SteamService.Friend friend;
        FriendEntry(SteamService.Friend friend) { this.friend = friend; }

        @Override public Text getNarration() {
            return Text.literal(friend.name() + (selected.contains(friend.id()) ? ", selected" : ""));
        }

        @Override
        public boolean mouseClicked(double mouseX, double mouseY, int button) {
            if (button != 0) return false;
            toggle(friend.id());
            return true;
        }

        @Override
        public boolean keyPressed(int keyCode, int scanCode, int modifiers) {
            if (keyCode != org.lwjgl.glfw.GLFW.GLFW_KEY_SPACE && keyCode != org.lwjgl.glfw.GLFW.GLFW_KEY_ENTER) return false;
            toggle(friend.id());
            return true;
        }

        @Override
        public void render(DrawContext context, int index, int y, int x, int width, int height,
                           int mouseX, int mouseY, boolean hovered, float delta) {
            boolean checked = selected.contains(friend.id());
            context.fill(x, y, x + width, y + height,
                    checked ? PartyUi.CARD_SELECTED : hovered ? PartyUi.CARD_HOVER : PartyUi.CARD);
            context.drawText(textRenderer, checked ? "✓" : "□", x + 7, y + 6, PartyUi.ACCENT, false);
            context.drawText(textRenderer, textRenderer.trimToWidth(friend.name(), width - 31),
                x + 24, y + 6, PartyUi.ACCENT, false);
        }
    }
}
