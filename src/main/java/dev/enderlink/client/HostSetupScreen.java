package dev.enderlink.client;

import dev.enderlink.steam.SteamService;
import dev.enderlink.world.JoinProtection;
import net.minecraft.client.gui.DrawContext;
import net.minecraft.client.gui.Element;
import net.minecraft.client.gui.Selectable;
import net.minecraft.client.gui.screen.Screen;
import net.minecraft.client.gui.widget.ButtonWidget;
import net.minecraft.client.gui.widget.ElementListWidget;
import net.minecraft.client.gui.widget.TextFieldWidget;
import net.minecraft.client.texture.NativeImage;
import net.minecraft.client.texture.NativeImageBackedTexture;
import net.minecraft.text.Text;
import net.minecraft.util.Identifier;
import net.minecraft.util.Util;
import net.minecraft.util.WorldSavePath;
import net.minecraft.world.level.LevelInfo;

import java.io.IOException;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.concurrent.CompletableFuture;
import java.util.function.BiConsumer;
import java.util.function.Consumer;

final class HostSetupScreen extends PartyScreen {
    private static final int STATUS_GREEN = 0xff76d77c;
    private static final int STATUS_RED = 0xffef8383;

    private enum Tab { MEMBERS, GENERAL, PACKS }
    record Settings(String name, JoinProtection access, List<Path> packs, TransportManager.Mode transport) {}
    record WorldDetails(String name, String version, LevelInfo info) {}
    private record Row(String title, String button, Runnable action, Path pack, boolean heading, boolean host, long peer) {
        Row(String title, String button, Runnable action, long peer) {
            this(title, button, action, null, false, false, peer);
        }
    }
    private record Preview(Identifier texture, int width, int height) {}

    private final Screen back;
    private final WorldDetails world;
    private final Path folder;
    private final SteamService steam;
    private final JoinProtection access;
    private final List<Path> availablePacks;
    private final BiConsumer<HostSetupScreen, Settings> launch;
    private final Runnable stopHosting;
    private final Consumer<Screen> advancedHosting;
    private final Set<Long> members = new LinkedHashSet<>();
    private final Set<Path> packs = new LinkedHashSet<>();
    private final Map<Path, Optional<Preview>> previews = new HashMap<>();
    private final Map<Long, CompletableFuture<SteamService.Avatar>> avatarRequests = new HashMap<>();
    private final Map<Long, Preview> avatars = new HashMap<>();
    private Tab tab = Tab.MEMBERS;
    private String name;
    private String status = "";
    private boolean adding;
    private boolean sharePacks;
    private boolean starting;
    private ButtonWidget start;
    private boolean online;
    private PartyUi.Toggle sharingSwitch;
    private int left, top, panelWidth, panelHeight, content, right;
    private BiConsumer<HostSetupScreen, Set<Long>> sessionTools;
    private TransportManager transports;
    private TransportManager.Mode transport = TransportManager.Mode.AUTO;

    HostSetupScreen(Screen back, WorldDetails world, Path folder, SteamService steam, JoinProtection access,
                    List<Path> availablePacks, WorldPackPreferences packPreferences, Runnable stopHosting,
                    Consumer<Screen> advancedHosting,
                    BiConsumer<HostSetupScreen, Settings> launch) {
        super(Text.literal("Host world setup"));
        this.back = back;
        this.world = world;
        this.folder = folder;
        this.steam = steam;
        this.access = access;
        this.availablePacks = availablePacks;
        this.launch = launch;
        this.stopHosting = stopHosting;
        this.advancedHosting = advancedHosting;
        name = world.name();
        packs.addAll(packPreferences.selected());
        sharePacks = packPreferences.enabled();
        if (access.membersOnly()) members.addAll(access.whitelist());
    }

    void sessionTools(BiConsumer<HostSetupScreen, Set<Long>> open) { sessionTools = open; }
    void transports(TransportManager manager, TransportManager.Mode mode) {
        transports = manager;
        transport = mode;
    }

    @Override
    protected void init() {
        online = isWorldOnline();
        panelWidth = Math.min(380, width - 16);
        panelHeight = Math.min(285, height - 16);
        left = (width - panelWidth) / 2;
        top = (height - panelHeight) / 2;
        setPanelBounds(left, top, panelWidth, panelHeight);
        content = left + 97;
        right = left + panelWidth - 10;
        int footer = top + panelHeight - 28;
        addDrawableChild(new PartyUi.IconButton(PartyUi.Icon.FOLDER, "Open world folder", right - 52, top + 8,
                false, () -> Util.getOperatingSystem().open(folder)));
        addDrawableChild(new PartyUi.IconButton(PartyUi.Icon.CLOSE, "Close host setup", right - 24, top + 8,
                false, this::close));
        addDrawableChild(new PartyUi.TabButton("Members", left + 9, top + 41, 72, tab == Tab.MEMBERS,
                () -> switchTab(Tab.MEMBERS)));
        addDrawableChild(new PartyUi.TabButton("General", left + 9, top + 66, 72, tab == Tab.GENERAL,
                () -> switchTab(Tab.GENERAL)));
        addDrawableChild(new PartyUi.TabButton("Packs", left + 9, top + 91, 72, tab == Tab.PACKS,
                () -> switchTab(Tab.PACKS)));
        if (sessionTools != null) addDrawableChild(PartyUi.socialButton("Session tools", left + 9, top + 116, 72, false,
                () -> { if (!starting) sessionTools.accept(this, Set.copyOf(members)); }));
        start = addDrawableChild(PartyUi.socialButton(online ? "Stop hosting" : "Start hosting",
                right - 94, footer, 94, !online, this::start));
        start.active = online || (!starting && !name.isBlank());
        if (tab == Tab.GENERAL) {
            var field = addDrawableChild(new TextFieldWidget(textRenderer, content, top + 54,
                    right - content, 20, Text.literal("World name")));
            field.setMaxLength(128);
            field.setEditableColor(PartyUi.ACCENT);
            field.setText(name);
            field.setEditable(!online);
            field.setChangedListener(text -> {
                name = text;
                start.active = !starting && !name.isBlank();
            });
            if (transports != null) {
                if (online && !transports.code().isEmpty()) {
                    addDrawableChild(PartyUi.socialButton("Copy join code", content, top + 81, right - content, false,
                            () -> client.keyboard.setClipboard(transports.code())));
                } else if (!online) {
                    addDrawableChild(PartyUi.socialButton("Transport: " + transport.label, content, top + 81,
                            right - content, false, () -> { if (!starting) { transport = transport.next(); clearAndInit(); } }));
                }
            }
            if (advancedHosting != null) {
                var advanced = addDrawableChild(PartyUi.socialButton("Advanced", content, footer, 75, false,
                        () -> { if (!starting) advancedHosting.accept(this); }));
                advanced.active = !online;
            }
        } else if (tab == Tab.MEMBERS) {
            var editMembers = addDrawableChild(PartyUi.socialButton(adding ? "Done" : "Add members", content, footer, 82,
                    false, () -> { if (!starting) { adding = !adding; clearAndInit(); } }));
            editMembers.active = !online;
            addDrawableChild(new SettingsList(memberRows(), top + 59));
        } else {
            sharingSwitch = addDrawableChild(new PartyUi.Toggle("Share resource packs",
                    right - PartyUi.Toggle.WIDTH - 7, top + 42,
                    sharePacks, () -> {
                        if (starting) return;
                        if (!savePackPreferences(!sharePacks, packs)) return;
                        sharePacks = !sharePacks;
                        sharingSwitch.setOn(sharePacks);
                    }));
            sharingSwitch.active = !online;
            addDrawableChild(new SettingsList(packRows(), top + 67));
        }
    }

    private void switchTab(Tab selected) {
        if (selected == tab || starting) return;
        tab = selected;
        adding = false;
        status = "";
        clearAndInit();
        revealPane(content, top + 40, right - content, panelHeight - 77);
    }

    private List<Row> memberRows() {
        var rows = new ArrayList<Row>();
        var friends = steam.friends();
        if (adding) {
            for (var friend : friends) {
                rows.add(new Row(friend.name(), members.contains(friend.id()) ? "Remove" : "Add",
                        () -> toggleMember(friend.id()), friend.id()));
            }
        } else {
            rows.add(new Row("", "", null, null, false, true, 0));
            for (long member : members) {
                String display = friends.stream().filter(friend -> friend.id() == member).map(SteamService.Friend::name)
                        .findFirst().orElse(Long.toUnsignedString(member));
                rows.add(new Row(display, "Remove", () -> toggleMember(member), member));
            }
        }
        return rows;
    }

    private String hostName() {
        String steamName = steam.localName();
        return steamName == null || steamName.isBlank() ? "Steam name unavailable" : steamName;
    }

    private List<Row> packRows() {
        if (availablePacks.isEmpty() && packs.isEmpty()) return List.of();
        var rows = new ArrayList<Row>();
        if (!packs.isEmpty()) {
            rows.add(new Row("Selected resource packs", "", null, null, true, false, 0));
            for (var pack : packs) rows.add(packRow(pack));
        }
        var available = availablePacks.stream().filter(pack -> !packs.contains(pack)).toList();
        if (!available.isEmpty()) {
            rows.add(new Row("Available resource packs", "", null, null, true, false, 0));
            for (var pack : available) rows.add(packRow(pack));
        }
        return rows;
    }

    private Row packRow(Path pack) {
        return new Row(pack.getFileName().toString(), "", () -> togglePack(pack), pack, false, false, 0);
    }

    private void toggleMember(long id) {
        if (starting) return;
        if (!members.remove(id)) {
            if (members.size() >= JoinProtection.MAX_WHITELIST_SIZE) {
                status = "The Members list is full.";
                return;
            }
            members.add(id);
        }
        refreshRows();
    }

    private void togglePack(Path pack) {
        if (starting) return;
        var updated = new LinkedHashSet<>(packs);
        if (!updated.remove(pack)) {
            if (updated.size() >= WorldSharing.MAX_PACKS) {
                status = "Select at most " + WorldSharing.MAX_PACKS + " packs.";
                return;
            }
            updated.add(pack);
        }
        if (!savePackPreferences(sharePacks, updated)) return;
        packs.clear();
        packs.addAll(updated);
        refreshRows();
    }

    private boolean savePackPreferences(boolean enabled, Set<Path> selected) {
        try {
            new WorldPackPreferences(enabled, List.copyOf(selected)).save(folder, availablePacks);
            status = "";
            return true;
        } catch (IOException error) {
            status = "Couldn't save this world's resource pack settings.";
            return false;
        }
    }

    private void refreshRows() {
        double scroll = children().stream().filter(SettingsList.class::isInstance).map(SettingsList.class::cast)
                .findFirst().map(SettingsList::getScrollAmount).orElse(0.0);
        status = "";
        client.execute(() -> {
            if (client.currentScreen != this) return;
            clearAndInit();
            children().stream().filter(SettingsList.class::isInstance).map(SettingsList.class::cast)
                    .findFirst().ifPresent(list -> list.setScrollAmount(scroll));
        });
    }

    private void start() {
        if (online && stopHosting != null) {
            stopHosting.run();
            clearAndInit();
            return;
        }
        if (starting || name.isBlank()) return;
        if (transport == TransportManager.Mode.STEAM && !steam.status().ready()) {
            client.setScreen(new SteamSetupScreen(this, steam));
            return;
        }
        starting = true;
        start.active = false;
        status = "Preparing world…";
        try {
            transport.save(folder);
        } catch (IOException error) {
            failed("Couldn't save this world's transport choice. " + error.getMessage());
            return;
        }
        var settings = stopHosting != null && !access.membersOnly() && members.isEmpty() ? access
                : access.withSettings(JoinProtection.Mode.MEMBERS_ONLY, members, access.allowOffline());
        launch.accept(this, new Settings(name.strip(), settings, sharePacks ? List.copyOf(packs) : List.of(), transport));
    }

    void failed(String message) {
        starting = false;
        start.active = !name.isBlank();
        status = message;
    }

    @Override public void tick() {
        if (online != isWorldOnline()) clearAndInit();
    }

    private boolean isWorldOnline() {
        if (stopHosting == null) return false;
        var server = client.getServer();
        return server != null && EnderLinkClient.sharing(server)
                && folder.equals(server.getSavePath(WorldSavePath.ROOT).toAbsolutePath().normalize());
    }

    @Override public void close() { if (!starting) client.setScreen(back); }
    @Override public boolean shouldPause() { return stopHosting == null || !starting; }

    @Override
    public void removed() {
        var textures = client.getTextureManager();
        previews.values().forEach(preview -> preview.ifPresent(icon -> textures.destroyTexture(icon.texture())));
        previews.clear();
        avatars.values().forEach(avatar -> textures.destroyTexture(avatar.texture()));
        avatars.clear();
        avatarRequests.clear();
    }

    @Override
    public void renderBackground(DrawContext context, int mouseX, int mouseY, float delta) {
        super.renderBackground(context, mouseX, mouseY, delta);
        PartyUi.frame(context, left, top, panelWidth, panelHeight);
        context.fill(left + 1, top + 2, right + 9, top + 34, PartyUi.CARD);
        context.fill(left + 1, top + 35, content - 8, top + panelHeight - 1, PartyUi.CARD);
        context.fill(left + 1, top + 34, right + 9, top + 35, PartyUi.RULE);
        context.fill(content - 8, top + 35, content - 7, top + panelHeight - 1, PartyUi.RULE);
        label(context, name, left + 12, top + 14, panelWidth - 80, PartyUi.ACCENT);
        int infoY = Math.max(top + 141, top + panelHeight - 67);
        String worldStatus = online ? "Online" : starting ? "Starting…" : "Offline";
        int statusColor = online ? STATUS_GREEN : starting ? PartyUi.MUTED : STATUS_RED;
        label(context, "Status", left + 12, infoY, 68, PartyUi.MUTED);
        label(context, worldStatus, left + 12, infoY + 10, 68, statusColor);
        label(context, "Host", left + 12, infoY + 24, 68, PartyUi.MUTED);
        label(context, online ? hostName() : "n/a", left + 12, infoY + 34, 68, PartyUi.ACCENT);
        label(context, "Version", left + 12, infoY + 48, 68, PartyUi.MUTED);
        label(context, world.version(), left + 12, infoY + 58, 68, PartyUi.ACCENT);
        if (tab == Tab.MEMBERS) {
            label(context, adding ? "Choose Steam friends" : "Members can join while hosting", content, top + 44,
                    right - content, PartyUi.MUTED);
            if (adding && steam.friends().isEmpty()) label(context, "No Steam friends available.", content, top + 65,
                    right - content, PartyUi.MUTED);
        } else if (tab == Tab.GENERAL) {
            label(context, "World name", content, top + 41, right - content, PartyUi.MUTED);
            var info = world.info();
            if (info != null) {
                locked(context, "Game mode", info.getGameMode().getTranslatableName().getString(), top + 87);
                locked(context, "Difficulty", info.getDifficulty().getTranslatableName().getString(), top + 113);
                locked(context, "Cheats", info.areCommandsAllowed() ? "On" : "Off", top + 139);
            } else label(context, "World settings unavailable.", content, top + 86, right - content, PartyUi.MUTED);
        } else {
            context.fill(content, top + 40, right, top + 64, PartyUi.CARD);
            label(context, "Share resource packs", content + 7, top + 48, right - content - 48, PartyUi.ACCENT);
            if (availablePacks.isEmpty() && packs.isEmpty()) {
                label(context, "No resource pack ZIPs or folders found.", content, top + 74, right - content, PartyUi.MUTED);
            }
        }
        label(context, status, content, top + panelHeight - 40, right - content, PartyUi.MUTED);
    }

    private void locked(DrawContext context, String label, String value, int y) {
        context.fill(content, y, right, y + 22, PartyUi.CARD);
        int half = (right - content) / 2;
        label(context, label, content + 6, y + 7, half - 4, PartyUi.ACCENT);
        label(context, value, content + half, y + 7, half - 4, PartyUi.MUTED);
    }

    private void label(DrawContext context, String text, int x, int y, int width, int color) {
        if (width > 0) context.drawText(textRenderer, textRenderer.trimToWidth(text, width), x, y, color, false);
    }

    private Optional<Preview> loadPreview(Path pack) {
        try {
            byte[] png = PackThumbnail.read(pack);
            if (png == null) return Optional.empty();
            NativeImage image = NativeImage.read(png);
            int width = image.getWidth();
            int height = image.getHeight();
            try {
                var texture = client.getTextureManager().registerDynamicTexture("enderlink_pack", new NativeImageBackedTexture(image));
                return Optional.of(new Preview(texture, width, height));
            } catch (RuntimeException error) {
                image.close();
                return Optional.empty();
            }
        } catch (IOException | RuntimeException error) {
            return Optional.empty();
        }
    }

    private void drawPreview(DrawContext context, Path pack, int x, int y) {
        context.fill(x, y, x + 18, y + 18, PartyUi.CARD_SELECTED);
        var preview = previews.computeIfAbsent(pack, this::loadPreview).orElse(null);
        if (preview == null) {
            PartyUi.Icon.FOLDER.render(context, x + 4, y + 4, PartyUi.MUTED);
            return;
        }
        double factor = 18.0 / Math.max(preview.width(), preview.height());
        int width = Math.max(1, (int) Math.round(preview.width() * factor));
        int height = Math.max(1, (int) Math.round(preview.height() * factor));
        context.drawTexture(preview.texture(), x + (18 - width) / 2, y + (18 - height) / 2, width, height,
                0f, 0f, preview.width(), preview.height(), preview.width(), preview.height());
    }

    private void drawMemberAvatar(DrawContext context, Row row, int x, int y) {
        long peer = row.host() ? steam.localPeer() : row.peer();
        Preview avatar = avatars.get(peer);
        if (avatar == null && peer != 0 && steam.status().ready()) {
            var request = avatarRequests.computeIfAbsent(peer, steam::avatar);
            var pixels = request.getNow(null);
            if (pixels != null) {
                avatar = uploadAvatar(pixels);
                if (avatar != null) avatars.put(peer, avatar);
                avatarRequests.put(peer, CompletableFuture.completedFuture(null));
            }
        }
        if (avatar == null) {
            context.fill(x, y, x + 18, y + 18, PartyUi.CARD_SELECTED);
            PartyUi.Icon.FRIENDS.render(context, x + 3, y + 4, PartyUi.MUTED);
        } else {
            context.drawTexture(avatar.texture(), x, y, 18, 18, 0f, 0f,
                    avatar.width(), avatar.height(), avatar.width(), avatar.height());
        }
        boolean online = row.host() ? steam.localOnline()
                : steam.friends().stream().anyMatch(friend -> friend.id() == peer && friend.online());
        context.fill(x + 12, y + 12, x + 20, y + 20, PartyUi.CARD);
        int color = online ? STATUS_GREEN : STATUS_RED;
        context.fill(x + 14, y + 13, x + 18, y + 19, color);
        context.fill(x + 13, y + 14, x + 19, y + 18, color);
    }

    private Preview uploadAvatar(SteamService.Avatar avatar) {
        NativeImage image = new NativeImage(avatar.width(), avatar.height(), false);
        try {
            byte[] rgba = avatar.rgba();
            for (int y = 0, offset = 0; y < avatar.height(); y++) {
                for (int x = 0; x < avatar.width(); x++, offset += 4) {
                    int abgr = (rgba[offset + 3] & 255) << 24 | (rgba[offset + 2] & 255) << 16
                            | (rgba[offset + 1] & 255) << 8 | (rgba[offset] & 255);
                    image.setColor(x, y, abgr);
                }
            }
            var texture = client.getTextureManager().registerDynamicTexture("enderlink_avatar", new NativeImageBackedTexture(image));
            return new Preview(texture, avatar.width(), avatar.height());
        } catch (RuntimeException error) {
            image.close();
            return null;
        }
    }

    private final class SettingsList extends ElementListWidget<SettingEntry> {
        SettingsList(List<Row> rows, int y) {
            super(HostSetupScreen.this.client, right - content, Math.max(1, top + panelHeight - 44 - y), y, 29);
            setX(content);
            centerListVertically = false;
            replaceEntries(rows.stream().map(SettingEntry::new).toList());
        }

        @Override public int getRowWidth() { return getWidth() - 16; }
        @Override protected int getScrollbarX() { return getX() + getWidth() - 6; }
        @Override protected boolean isScrollbarVisible() { return false; }
        @Override protected void drawMenuListBackground(DrawContext context) {}
        @Override protected void drawHeaderAndFooterSeparators(DrawContext context) {}

        @Override
        protected void renderDecorations(DrawContext context, int mouseX, int mouseY) {
            int maxScroll = getMaxScroll();
            int height = getHeight();
            if (maxScroll <= 0 || height < 12) return;
            int thumb = Math.min(height - 8, Math.max(32, height * height / getMaxPosition()));
            int y = getY() + (int) (getScrollAmount() * (height - thumb) / maxScroll);
            int x = getScrollbarX();
            boolean hovered = mouseX >= x && mouseX < x + 6 && mouseY >= getY() && mouseY < getBottom();
            context.fill(x + 2, getY(), x + 5, getBottom(), PartyUi.RULE);
            context.fill(x + 2, y, x + 5, y + thumb, hovered ? PartyUi.ACCENT : PartyUi.TEAL);
        }
    }

    private final class SettingEntry extends ElementListWidget.Entry<SettingEntry> {
        private final Row row;
        private final ButtonWidget action;

        SettingEntry(Row row) {
            this.row = row;
            if (row.pack() != null) {
                boolean selected = packs.contains(row.pack());
                action = new PartyUi.IconButton(selected ? PartyUi.Icon.MINUS : PartyUi.Icon.PLUS,
                        (selected ? "Remove " : "Add ") + row.title(), 0, 0, false, row.action());
                action.setDimensions(16, 16);
            } else {
                action = row.action() == null ? null : PartyUi.socialButton(row.button(), 0, 0, 49,
                        row.button().equals("Add"), row.action());
            }
            if (action != null) action.active = !online;
        }

        @Override public List<? extends Element> children() { return action == null ? List.of() : List.of(action); }
        @Override public List<? extends Selectable> selectableChildren() { return action == null ? List.of() : List.of(action); }

        @Override
        public void render(DrawContext context, int index, int y, int x, int width, int height,
                           int mouseX, int mouseY, boolean hovered, float delta) {
            if (row.heading()) {
                String heading = textRenderer.trimToWidth(row.title(), Math.max(0, width - 17));
                context.drawText(textRenderer, heading, x + 3, y + 8, PartyUi.MUTED, false);
                int line = x + 9 + textRenderer.getWidth(heading);
                if (line < x + width - 3) context.fill(line, y + 12, x + width - 3, y + 13, PartyUi.RULE);
                return;
            }
            context.fill(x, y, x + width, y + height, hovered ? PartyUi.CARD_HOVER : PartyUi.CARD);
            int labelOffset = 30;
            if (row.pack() != null) drawPreview(context, row.pack(), x + 6, y + 4);
            else drawMemberAvatar(context, row, x + 6, y + 4);
            int labelWidth = width - labelOffset - (action == null ? 6 : action.getWidth() + 8);
            if (row.host() && labelWidth > PartyUi.Icon.CROWN.width() + 4) {
                String host = textRenderer.trimToWidth(hostName(), labelWidth - PartyUi.Icon.CROWN.width() - 4);
                label(context, host, x + labelOffset, y + 8, labelWidth, PartyUi.ACCENT);
                PartyUi.Icon.CROWN.render(context, x + labelOffset + textRenderer.getWidth(host) + 4, y + 8, 0xffe6bd70);
            } else {
                label(context, row.host() ? hostName() : row.title(), x + labelOffset, y + 8, labelWidth, PartyUi.ACCENT);
            }
            if (action != null) {
                action.setPosition(x + width - action.getWidth() - 4, y + (height - action.getHeight()) / 2);
                action.render(context, mouseX, mouseY, delta);
            }
        }
    }
}
