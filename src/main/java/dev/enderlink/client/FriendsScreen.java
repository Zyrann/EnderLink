package dev.enderlink.client;

import dev.enderlink.SafeMode;
import dev.enderlink.steam.DirectMessage;
import dev.enderlink.steam.SteamService;
import net.minecraft.client.gui.DrawContext;
import net.minecraft.client.gui.Element;
import net.minecraft.client.gui.Selectable;
import net.minecraft.client.gui.screen.Screen;
import net.minecraft.client.gui.widget.AlwaysSelectedEntryListWidget;
import net.minecraft.client.gui.widget.ButtonWidget;
import net.minecraft.client.gui.widget.ElementListWidget;
import net.minecraft.client.gui.widget.TextFieldWidget;
import net.minecraft.text.OrderedText;
import net.minecraft.text.Text;
import org.lwjgl.glfw.GLFW;

import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.HashMap;

final class FriendsScreen extends PartyScreen {
    private enum Tab { CHAT, FRIENDS }
    private record Row(Object key, String name, String status, int color,
                       SteamService.Friend friend, SteamService.Notice notice, SocialChat.Group group) {}

    private final Screen back;
    private final EnderLinkClient link;
    private Tab tab = Tab.CHAT;
    private Object selectedKey;
    private List<Row> rows = List.of();
    private List<SocialChat.Line> lines = List.of();
    private Row selected;
    private volatile String message = "";
    private Roster roster;
    private FriendList friendList;
    private Transcript transcript;
    private TextFieldWidget search;
    private TextFieldWidget composer;
    private ButtonWidget groups;
    private ButtonWidget primary, secondary, send;
    private PartyUi.IconButton mute;
    private boolean sending;
    private boolean focusComposer;
    private int left, top, panelWidth, panelHeight, rosterWidth, detailLeft, detailWidth;

    FriendsScreen(Screen back, EnderLinkClient link) {
        super(Text.literal("EnderLink Social"));
        this.back = back;
        this.link = link;
    }

    void showMessage(String text) { message = text; }

    @Override
    protected void init() {
        panelWidth = Math.min(700, width - 16);
        panelHeight = Math.min(386, height - 16);
        left = (width - panelWidth) / 2;
        top = (height - panelHeight) / 2;
        rosterWidth = Math.clamp(panelWidth / 3, 100, 212);
        detailLeft = left + rosterWidth + 10;
        int right = left + panelWidth - 10;
        detailWidth = right - detailLeft;
        int footer = top + panelHeight - 28;

        icon(PartyUi.Icon.BACK, "Back", left + 10, top + 10, false, this::close);
        groups = button("Make Group", right - 76, top + 10, 76, true, this::makeGroup);
        button("Join code", right - 65, top + 37, 65, false,
                () -> client.setScreen(new JoinCodeScreen(this, link)));
        if (!link.steam().status().ready()) button("Steam", left + 108, top + 37, 50, false,
                () -> client.setScreen(new SteamSetupScreen(this, link.steam())));
        addDrawableChild(new PartyUi.TabButton("Chat", left + 10, top + 37, 40,
                tab == Tab.CHAT, () -> switchTab(Tab.CHAT)));
        addDrawableChild(new PartyUi.TabButton("Friends", left + 54, top + 37, 51,
                tab == Tab.FRIENDS, () -> switchTab(Tab.FRIENDS)));

        String query = search == null ? "" : search.getText();
        search = addDrawableChild(new PartyUi.IconField(textRenderer, left + 10, top + 67,
                tab == Tab.CHAT ? rosterWidth - 18 : panelWidth - 20, "Search", PartyUi.Icon.SEARCH));
        search.setMaxLength(80);
        search.setText(query);
        search.setChangedListener(ignored -> tick());
        if (tab == Tab.FRIENDS) {
            double previousScroll = friendList == null ? 0 : friendList.getScrollAmount();
            friendList = addDrawableChild(new FriendList());
            roster = null;
            composer = null;
            tick();
            friendList.setScrollAmount(previousScroll);
            return;
        }

        double previousScroll = roster == null ? 0 : roster.getScrollAmount();
        friendList = null;
        roster = addDrawableChild(new Roster());
        transcript = addDrawableChild(new Transcript());
        int secondWidth = Math.min(70, detailWidth / 2 - 3);
        primary = button("Request", detailLeft, top + 92, Math.min(104, detailWidth - secondWidth - 5), true, this::primary);
        secondary = button("Invite", right - secondWidth, top + 92, secondWidth, false, this::secondary);
        mute = icon(PartyUi.Icon.MUTE, "Mute friend", right - 24, top + 66, false, this::mute);
        composer = addDrawableChild(new PartyUi.IconField(textRenderer, detailLeft, footer, detailWidth - 29,
                "Write a message", PartyUi.Icon.MESSAGE));
        composer.setMaxLength(DirectMessage.MAX_LENGTH);
        composer.setText(link.chat().draft(selectedKey));
        send = icon(PartyUi.Icon.SEND, "Send", right - 24, footer, true, this::send);
        rows = List.of();
        lines = List.of();
        selected = null;
        composer.setChangedListener(text -> {
            link.chat().draft(selectedKey, text);
            updateSend();
        });
        tick();
        roster.setScrollAmount(previousScroll);
    }

    private ButtonWidget button(String label, int x, int y, int size, boolean primary, Runnable run) {
        return addDrawableChild(PartyUi.socialButton(label, x, y, size, primary, run));
    }

    private PartyUi.IconButton icon(PartyUi.Icon icon, String label, int x, int y, boolean primary, Runnable run) {
        return addDrawableChild(new PartyUi.IconButton(icon, label, x, y, primary, run));
    }

    private void switchTab(Tab value) {
        if (tab == value) return;
        tab = value;
        search = null;
        clearAndInit();
        revealPane(left + 2, top + 63, panelWidth - 4, panelHeight - 65);
    }

    private void openFriend(SteamService.Friend friend) {
        link.chat().openDirect(friend.id(), friend.name());
        selectedKey = friend.id();
        switchTab(Tab.CHAT);
        // The old Friends row still handles the click after switching tabs.
        focusComposer = true;
    }

    private void makeGroup() {
        client.setScreen(new MakeGroupScreen(this, link, group -> {
            tab = Tab.CHAT;
            selectedKey = group.id;
            search = null;
            client.setScreen(this);
        }));
    }

    private void primary() {
        if (selected == null) return;
        if (selected.notice() != null) {
            link.review(this, selected.notice());
        } else if (selected.group() != null && selected.group().pending) {
            link.chat().join(link.steam(), selected.group(), () -> showMessage("Joined group."), this::showMessage);
        } else if (selected.friend() != null) {
            joinFriend(selected.friend());
        }
    }

    private void joinFriend(SteamService.Friend friend) {
        if (friend.membersWorld()) link.join(this, friend.id());
        else link.steam().requestJoin(friend.id(), this::showMessage);
    }

    private void secondary() {
        if (selected == null) return;
        if (selected.group() != null) {
            link.chat().leave(link.steam(), selected.group(), this::showMessage);
            roster.setSelected(null);
            tick();
        } else if (selected.friend() != null) {
            link.steam().invite(selected.friend().id(), this::showMessage);
        }
    }

    private void mute() {
        if (selected == null || selected.friend() == null) return;
        link.chat().toggleMute(selected.friend().id());
        tick();
    }

    private boolean chatting() {
        return tab == Tab.CHAT && selected != null && (selected.friend() != null
                || selected.group() != null && !selected.group().pending);
    }

    private void updateSend() {
        if (composer == null || send == null) return;
        boolean canType = chatting() && !sending;
        send.active = canType && selectedOnline() && !composer.getText().isBlank();
        composer.setEditable(canType);
    }

    private boolean selectedOnline() {
        var steam = link.steam();
        if (!steam.status().ready() || selected == null) return false;
        if (selected.friend() != null) return selected.friend().online();
        var group = selected.group();
        return group != null && (group.owner == steam.localPeer()
                || steam.friends().stream().anyMatch(friend -> friend.id() == group.owner && friend.online()));
    }

    private void send() {
        if (!send.visible || !send.active || selected == null) return;
        String text = composer.getText().strip();
        var recipient = selected;
        sending = true;
        updateSend();
        Runnable sent = () -> {
            sending = false;
            link.chat().draft(recipient.key(), "");
            if (composer != null && recipient.key().equals(selectedKey)) composer.setText("");
            message = "";
            tick();
        };
        java.util.function.Consumer<String> failure = error -> {
            sending = false;
            showMessage(error);
            tick();
        };
        if (recipient.group() == null) link.chat().sendDirect(link.steam(), recipient.friend().id(), text, sent, failure);
        else link.chat().sendGroup(link.steam(), recipient.group(), text, sent, failure);
    }

    @Override
    public boolean keyPressed(int keyCode, int scanCode, int modifiers) {
        if (composer != null && composer.isFocused() && send.visible
                && (keyCode == GLFW.GLFW_KEY_ENTER || keyCode == GLFW.GLFW_KEY_KP_ENTER)) {
            send();
            return true;
        }
        return super.keyPressed(keyCode, scanCode, modifiers);
    }

    @Override
    public void tick() {
        if (search == null) return;
        var steam = link.steam();
        boolean ready = SafeMode.failure() == null && steam.status().ready();
        boolean hosting = ready && steam.hosting();
        groups.active = SafeMode.failure() == null;
        var notices = link.notices();
        String query = search.getText().strip().toLowerCase(Locale.ROOT);
        if (tab == Tab.FRIENDS) {
            friendList.update(steam.friends().stream().filter(friend -> matches(friend.name(), query)).toList(), ready, hosting);
            return;
        }

        var available = new ArrayList<Row>();
        for (var group : link.chat().groups()) {
            available.add(new Row(group.id, group.title, group.pending ? "Group invitation" : "Group chat",
                    PartyUi.ACCENT, null, null, group));
        }
        var friendsById = new HashMap<Long, SteamService.Friend>();
        for (var friend : steam.friends()) friendsById.put(friend.id(), friend);
        for (var contact : link.chat().contacts()) {
            var friend = friendsById.getOrDefault(contact.id(), new SteamService.Friend(contact.id(), contact.name(), false, false));
            var notice = notices.stream().filter(item -> item.from() == contact.id()).findFirst().orElse(null);
            available.add(new Row(friend.id(), friend.name(), notice == null ? presence(friend) : noticeTitle(notice),
                    notice != null ? PartyUi.ACCENT : friend.online() ? PartyUi.ONLINE : PartyUi.MUTED, friend, notice, null));
        }
        var filtered = available.stream().filter(row -> matches(row.name(), query)).toList();
        if (!filtered.equals(rows)) {
            rows = filtered;
            roster.populate();
        }
        refreshDetail(ready, hosting);
        if (focusComposer && composer.visible) {
            focusComposer = false;
            setInitialFocus(composer);
        }
    }

    private static boolean matches(String name, String query) {
        return name.toLowerCase(Locale.ROOT).contains(query);
    }

    private static String presence(SteamService.Friend friend) {
        return friend.hosting() ? "Sharing a world" : friend.online() ? "Online" : "Offline";
    }

    private void refreshDetail(boolean ready, boolean hosting) {
        boolean hasSelection = selected != null;
        var friend = hasSelection ? selected.friend() : null;
        var group = hasSelection ? selected.group() : null;
        boolean pendingRequest = friend != null && link.steam().requestPending(friend.id());
        primary.visible = ready && hasSelection && (selected.notice() != null || group != null && group.pending
                || friend != null && (friend.hosting() || pendingRequest));
        primary.active = !pendingRequest || hasSelection && (selected.notice() != null || friend.membersWorld());
        primary.setMessage(Text.literal(!hasSelection ? "" : selected.notice() != null ? "Review"
                : group != null ? "Join group" : friend != null && friend.membersWorld() ? "Join world"
                : pendingRequest ? "Requested" : "Request to join"));
        secondary.visible = ready && (group != null || hosting && friend != null && friend.online());
        secondary.setMessage(Text.literal(group == null ? "Invite" : group.pending ? "Decline"
                : group.owner == link.steam().localPeer() ? "Close group" : "Leave group"));
        mute.visible = friend != null;
        boolean muted = friend != null && link.chat().muted(friend.id());
        mute.setIcon(muted ? PartyUi.Icon.UNMUTE : PartyUi.Icon.MUTE, muted ? "Unmute friend" : "Mute friend");
        boolean chatting = chatting();
        transcript.visible = chatting;
        composer.visible = chatting;
        send.visible = chatting;
        updateSend();

        List<SocialChat.Line> current = chatting ? group == null ? link.chat().chat(friend.id())
                : List.copyOf(group.lines) : List.of();
        if (!current.equals(lines)) {
            lines = current;
            transcript.populate(lines, false);
        }
    }

    private static String noticeTitle(SteamService.Notice notice) {
        return notice.kind() == SteamService.NoticeKind.REQUEST ? "Join request" : "World invitation";
    }

    @Override public void close() {
        link.chat().flush();
        client.setScreen(back);
    }

    @Override
    public void renderBackground(DrawContext context, int mouseX, int mouseY, float delta) {
        super.renderBackground(context, mouseX, mouseY, delta);
        setPanelBounds(left, top, panelWidth, panelHeight);
        PartyUi.frame(context, left, top, panelWidth, panelHeight);
        context.fill(left + 1, top + 62, left + panelWidth - 1, top + 63, PartyUi.RULE);
        label(context, getTitle().getString(), left + 42, top + 16, panelWidth - 138, PartyUi.ACCENT);
        String status = SafeMode.failure() == null ? message : SafeMode.failure();
        if (status.isEmpty()) status = link.chat().storageWarning();
        if (tab == Tab.FRIENDS) {
            if (friendList.children().isEmpty()) {
                String empty = !search.getText().isBlank() ? "No matches." : link.steam().status().ready()
                        ? "No Steam friends." : link.steam().status().message();
                label(context, empty, left + 12, top + 101, panelWidth - 25, PartyUi.MUTED);
            }
            label(context, status, left + 12, top + panelHeight - 15, panelWidth - 24, PartyUi.MUTED);
            return;
        }
        context.fill(left + rosterWidth + 2, top + 63, left + rosterWidth + 3, top + panelHeight - 1, PartyUi.RULE);
        if (rows.isEmpty()) {
            String empty = !search.getText().isBlank() ? "No matches." : link.steam().status().ready()
                    ? "No chats yet." : "Steam unavailable.";
            label(context, empty, left + 12, top + 98, rosterWidth - 21, PartyUi.MUTED);
        }
        if (selected == null) {
            String heading = rows.isEmpty() ? "Open a chat from Friends to get started." : "Select a chat.";
            if (!link.steam().status().ready()) heading = link.steam().status().message();
            label(context, heading, detailLeft, top + 74, detailWidth, PartyUi.MUTED);
        } else {
            label(context, selected.name(), detailLeft, top + 67, detailWidth - (mute.visible ? 30 : 0), PartyUi.ACCENT);
            label(context, selected.status(), detailLeft, top + 79, detailWidth - (mute.visible ? 30 : 0), selected.color());
            if (lines.isEmpty() && chatting()) {
                label(context, "No messages yet.", detailLeft + 3, top + 122, detailWidth - 6, PartyUi.MUTED);
            } else if (selected.group() != null && selected.group().pending) {
                label(context, "Invited by " + friendName(selected.group().owner), detailLeft, top + 122, detailWidth, PartyUi.MUTED);
            }
        }
        if (status.isEmpty() && chatting() && !selectedOnline()) {
            status = selected.group() == null ? "Friend offline. You can still write a draft."
                    : "Group owner offline. You can still write a draft.";
        }
        label(context, status, detailLeft, top + panelHeight - 40, detailWidth, PartyUi.MUTED);
    }

    private String friendName(long id) {
        return link.steam().friends().stream().filter(friend -> friend.id() == id)
                .map(SteamService.Friend::name).findFirst().orElse("a Steam friend");
    }

    private void label(DrawContext context, String text, int x, int y, int width, int color) {
        if (width > 0) context.drawText(textRenderer, textRenderer.trimToWidth(text, width), x, y, color, false);
    }

    private final class FriendList extends ElementListWidget<FriendEntry> {
        private List<SteamService.Friend> displayed = List.of();

        FriendList() {
            super(FriendsScreen.this.client, panelWidth - 20, Math.max(1, panelHeight - 112), top + 92, 32);
            setX(left + 10);
            centerListVertically = false;
        }

        void update(List<SteamService.Friend> friends, boolean ready, boolean hosting) {
            if (!friends.equals(displayed)) {
                double scroll = getScrollAmount();
                displayed = friends;
                setFocused(null);
                setSelected(null);
                replaceEntries(friends.stream().map(FriendEntry::new).toList());
                setScrollAmount(scroll);
            }
            for (var row : children()) row.update(ready, hosting);
        }

        @Override public int getRowWidth() { return getWidth() - 18; }
        @Override protected int getScrollbarX() { return getX() + getWidth() - 6; }
        @Override protected void drawMenuListBackground(DrawContext context) {}
        @Override protected void drawHeaderAndFooterSeparators(DrawContext context) {}
        @Override protected void drawSelectionHighlight(DrawContext context, int y, int width, int height,
                                                        int borderColor, int fillColor) {}
    }

    private final class FriendEntry extends ElementListWidget.Entry<FriendEntry> {
        private final SteamService.Friend friend;
        private final ButtonWidget open;
        private final ButtonWidget request;
        private final ButtonWidget invite;
        private final List<ButtonWidget> actions;

        FriendEntry(SteamService.Friend friend) {
            this.friend = friend;
            open = new PartyUi.IconButton(PartyUi.Icon.MESSAGE, "Open chat with " + friend.name(), 0, 0, true,
                    () -> openFriend(friend));
            request = PartyUi.socialButton("Request", 0, 0, 60, false,
                    () -> joinFriend(friend));
            invite = PartyUi.socialButton("Invite", 0, 0, 48, false,
                    () -> link.steam().invite(friend.id(), FriendsScreen.this::showMessage));
            actions = List.of(open, request, invite);
        }

        void update(boolean ready, boolean hosting) {
            boolean requested = link.steam().requestPending(friend.id());
            request.visible = ready && (friend.hosting() || requested);
            request.active = friend.membersWorld() || !requested;
            request.setMessage(Text.literal(friend.membersWorld() ? "Join" : requested ? "Requested" : "Request"));
            invite.visible = hosting && friend.online();
        }

        @Override public List<? extends Element> children() { return actions.stream().filter(button -> button.visible).toList(); }
        @Override public List<? extends Selectable> selectableChildren() { return actions.stream().filter(button -> button.visible).toList(); }

        @Override
        public void render(DrawContext context, int index, int y, int x, int width, int height,
                           int mouseX, int mouseY, boolean hovered, float delta) {
            int right = x + width;
            context.fill(x, y, right, y + height, hovered ? PartyUi.CARD_HOVER : PartyUi.CARD);
            context.fill(x, y, x + 2, y + height, friend.online() ? PartyUi.ONLINE : PartyUi.MUTED);
            int nextX = right - 6;
            for (var action : actions) {
                if (!action.visible) continue;
                nextX -= action.getWidth();
                action.setPosition(nextX, y + 4);
                action.render(context, mouseX, mouseY, delta);
                nextX -= 5;
            }
            label(context, friend.name(), x + 8, y + 5, nextX - x - 12, PartyUi.ACCENT);
            label(context, presence(friend), x + 8, y + 16, nextX - x - 12, PartyUi.MUTED);
        }
    }

    private final class Roster extends SocialList<RosterEntry> {
        Roster() {
            super(left + 9, top + 91, rosterWidth - 15, Math.max(1, panelHeight - 101), 32);
        }

        void populate() {
            var entries = rows.stream().map(RosterEntry::new).toList();
            double scroll = getScrollAmount();
            setFocused(null);
            replaceEntries(entries);
            var match = entries.stream().filter(entry -> entry.row.key().equals(selectedKey)).findFirst().orElse(null);
            setSelected(match);
            setScrollAmount(scroll);
        }

        @Override
        public void setSelected(RosterEntry entry) {
            super.setSelected(entry);
            Object key = entry == null ? null : entry.row.key();
            if (!java.util.Objects.equals(key, selectedKey)) {
                selectedKey = key;
                composer.setText(link.chat().draft(key));
                lines = List.of();
                transcript.populate(lines, true);
                message = "";
            }
            selected = entry == null ? null : entry.row;
            refreshDetail(SafeMode.failure() == null && link.steam().status().ready(), link.steam().hosting());
        }
    }

    private final class RosterEntry extends AlwaysSelectedEntryListWidget.Entry<RosterEntry> {
        private final Row row;

        RosterEntry(Row row) { this.row = row; }
        @Override public Text getNarration() { return Text.literal(row.name() + ", " + row.status()); }

        @Override
        public void render(DrawContext context, int index, int y, int x, int width, int height,
                           int mouseX, int mouseY, boolean hovered, float delta) {
            boolean active = roster.getSelectedOrNull() == this;
            context.fill(x, y, x + width, y + height,
                    active ? PartyUi.CARD_SELECTED : hovered ? PartyUi.CARD_HOVER : PartyUi.CARD);
            context.fill(x, y, x + 2, y + height, row.color());
            label(context, row.name(), x + 8, y + 5, width - 13, PartyUi.ACCENT);
            label(context, row.status(), x + 8, y + 16, width - 13, PartyUi.MUTED);
        }
    }

    private final class Transcript extends SocialList<TranscriptEntry> {
        Transcript() {
            super(detailLeft, top + 115, detailWidth, Math.max(1, panelHeight - 158), 14);
        }

        void populate(List<SocialChat.Line> lines, boolean reset) {
            boolean follow = reset || getScrollAmount() >= getMaxScroll() - 4;
            var entries = new ArrayList<TranscriptEntry>();
            for (var line : lines) {
                entries.add(new TranscriptEntry(Text.literal(line.author()).asOrderedText(), line.own(), true));
                textRenderer.wrapLines(Text.literal(line.text()), Math.max(20, getRowWidth() - 18))
                        .forEach(text -> entries.add(new TranscriptEntry(text, line.own(), false)));
            }
            replaceEntries(entries);
            if (follow) setScrollAmount(getMaxScroll());
            else refreshScroll();
        }
    }

    private final class TranscriptEntry extends AlwaysSelectedEntryListWidget.Entry<TranscriptEntry> {
        private final OrderedText text;
        private final boolean own, header;

        TranscriptEntry(OrderedText text, boolean own, boolean header) {
            this.text = text;
            this.own = own;
            this.header = header;
        }

        @Override public Text getNarration() { return Text.empty(); }
        @Override public boolean mouseClicked(double mouseX, double mouseY, int button) { return false; }

        @Override
        public void render(DrawContext context, int index, int y, int x, int width, int height,
                           int mouseX, int mouseY, boolean hovered, float delta) {
            int textWidth = textRenderer.getWidth(text);
            int textX = own ? x + width - textWidth - 5 : x + 5;
            if (!header) context.fill(textX - 4, y - 1, textX + textWidth + 4, y + 12,
                    own ? PartyUi.CARD_SELECTED : PartyUi.CARD);
            context.drawText(textRenderer, text, textX, y + 1, PartyUi.ACCENT, false);
        }
    }

    private abstract class SocialList<T extends AlwaysSelectedEntryListWidget.Entry<T>> extends AlwaysSelectedEntryListWidget<T> {
        SocialList(int x, int y, int width, int height, int rowHeight) {
            super(FriendsScreen.this.client, width, height, y, rowHeight);
            setX(x);
            centerListVertically = false;
        }

        @Override public int getRowWidth() { return getWidth() - 20; }
        @Override protected int getScrollbarX() { return getX() + getWidth() - 7; }
        @Override protected void drawMenuListBackground(DrawContext context) {}
        @Override protected void drawHeaderAndFooterSeparators(DrawContext context) {}
        @Override protected void drawSelectionHighlight(DrawContext context, int y, int width, int height,
                                                        int borderColor, int fillColor) {}
    }
}
