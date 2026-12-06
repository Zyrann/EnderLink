package dev.enderlink.client;

import dev.enderlink.SafeMode;
import dev.enderlink.steam.SteamService;
import dev.enderlink.transport.JoinCode;
import net.minecraft.client.gui.DrawContext;
import net.minecraft.client.gui.screen.Screen;
import net.minecraft.client.gui.screen.world.SelectWorldScreen;
import net.minecraft.client.gui.widget.ButtonWidget;
import net.minecraft.client.gui.widget.TextFieldWidget;
import net.minecraft.text.Text;

import java.util.ArrayList;
import java.util.List;

final class FriendsScreen extends Screen {
    private static final int ROW_HEIGHT = 23;
    private static final int ROW_TOP = 98;

    private record Row(long peer, String name, String status, boolean join, boolean invite, boolean dismiss) {}
    private record Actions(ButtonWidget join, ButtonWidget other) {}

    private final Screen back;
    private final EnderLinkClient link;
    private final List<Actions> actions = new ArrayList<>();
    private List<Row> rows = List.of();
    private String codeInput = "";
    private volatile String message = "";
    private TextFieldWidget codeEntry;
    private ButtonWidget host;
    private ButtonWidget copy;
    private ButtonWidget joinCode;
    private ButtonWidget previous;
    private ButtonWidget next;
    private int page;
    private int left;
    private int contentWidth;

    FriendsScreen(Screen back, EnderLinkClient link) {
        super(Text.literal("EnderLink Friends"));
        this.back = back;
        this.link = link;
    }

    void showMessage(String text) { message = text; }

    @Override
    protected void init() {
        contentWidth = Math.min(438, width - 24);
        left = (width - contentWidth) / 2;
        int right = left + contentWidth;
        int half = (contentWidth - 5) / 2;
        host = button("Open to friends", left, 39, half, () -> {
            if (!link.steam().status().ready()) {
                client.setScreen(new SteamSetupScreen(this, link.steam()));
            } else if (link.steam().code() != null) {
                link.stopHosting();
                showMessage("Your world is closed to EnderLink players.");
            } else if (client.getServer() != null) {
                link.host(this, this::showMessage);
            } else {
                client.setScreen(new SelectWorldScreen(this));
            }
        });
        copy = button("Copy join code", right - half, 39, half, () -> {
            JoinCode code = link.steam().code();
            if (code != null) {
                client.keyboard.setClipboard(code.toString());
                showMessage("Join code copied. Share it with people you want in this world.");
            }
        });
        codeEntry = new TextFieldWidget(textRenderer, left, 65, contentWidth - 82, 20, Text.literal("Join code"));
        codeEntry.setMaxLength(40);
        codeEntry.setPlaceholder(Text.literal("Paste a join code"));
        codeEntry.setText(codeInput);
        codeEntry.setChangedListener(value -> codeInput = value);
        addDrawableChild(codeEntry);
        joinCode = button("Join by code", right - 78, 65, 78, () -> {
            try {
                JoinCode code = JoinCode.parse(codeInput);
                link.join(this, code.host(), code.token());
            } catch (IllegalArgumentException error) {
                showMessage(error.getMessage());
            }
        });

        actions.clear();
        int visible = Math.max(1, (height - ROW_TOP - 31) / ROW_HEIGHT);
        for (int index = 0; index < visible; index++) {
            int row = index;
            int y = ROW_TOP + index * ROW_HEIGHT;
            ButtonWidget join = button("Join", right - 106, y, 49, () -> {
                Row friend = rowAt(row);
                if (friend != null && friend.join()) {
                    link.dismissInvite(friend.peer());
                    link.join(this, friend.peer(), 0);
                }
            });
            ButtonWidget other = button("Invite", right - 54, y, 54, () -> {
                Row friend = rowAt(row);
                if (friend == null) return;
                if (friend.dismiss()) link.dismissInvite(friend.peer());
                else if (friend.invite()) link.steam().invite(friend.peer(), this::showMessage);
            });
            actions.add(new Actions(join, other));
        }
        previous = button("Previous", left, height - 24, 65, () -> { page--; tick(); });
        next = button("Next", right - 65, height - 24, 65, () -> { page++; tick(); });
        button("Back", width / 2 - 35, height - 24, 70, this::close);
        tick();
    }

    private ButtonWidget button(String label, int x, int y, int width, Runnable action) {
        return addDrawableChild(ButtonWidget.builder(Text.literal(label), widget -> action.run())
                .dimensions(x, y, width, 20).build());
    }

    @Override
    public void tick() {
        var steam = link.steam();
        boolean ready = SafeMode.failure() == null && steam.status().ready();
        boolean hosting = ready && steam.code() != null;
        host.active = SafeMode.failure() == null;
        host.setMessage(Text.literal(!ready ? "Steam setup" : hosting ? "Close world sharing"
                : client.getServer() != null ? "Open to friends" : "Choose a world"));
        copy.active = hosting;
        joinCode.active = ready && !codeInput.isBlank();
        var available = new ArrayList<Row>();
        List<SteamService.Invite> invites = link.invites();
        for (var invite : invites) available.add(new Row(invite.from(), invite.name(), "Invite received", ready, false, true));
        for (var friend : steam.friends()) {
            if (invites.stream().anyMatch(invite -> invite.from() == friend.id())) continue;
            String status = friend.hosting() ? "Hosting" : friend.online() ? "Online" : "Offline";
            available.add(new Row(friend.id(), friend.name(), status, ready && friend.hosting(), hosting && friend.online(), false));
        }
        rows = available;
        int lastPage = Math.max(0, (rows.size() - 1) / actions.size());
        page = Math.clamp(page, 0, lastPage);
        previous.active = page > 0;
        next.active = page < lastPage;
        for (int index = 0; index < actions.size(); index++) {
            Row row = rowAt(index);
            Actions buttons = actions.get(index);
            buttons.join().visible = row != null;
            buttons.other().visible = row != null;
            buttons.join().active = row != null && row.join();
            buttons.other().active = row != null && (row.dismiss() || row.invite());
            buttons.other().setMessage(Text.literal(row != null && row.dismiss() ? "Dismiss" : "Invite"));
        }
    }

    private Row rowAt(int position) {
        int index = page * actions.size() + position;
        return index < rows.size() ? rows.get(index) : null;
    }

    @Override public void close() { client.setScreen(back); }
    @Override public boolean shouldPause() { return false; }

    @Override
    public void render(DrawContext context, int mouseX, int mouseY, float delta) {
        super.render(context, mouseX, mouseY, delta);
        context.drawCenteredTextWithShadow(textRenderer, getTitle(), width / 2, 9, 0xffffff);
        String subtitle = SafeMode.failure() != null ? SafeMode.failure()
                : message.isEmpty() ? link.steam().status().message() : message;
        var lines = textRenderer.wrapLines(Text.literal(subtitle), contentWidth);
        int y = 21;
        for (var line : lines.subList(0, Math.min(2, lines.size()))) {
            context.drawCenteredTextWithShadow(textRenderer, line, width / 2, y, 0xd0d0d0);
            y += 9;
        }
        if (rows.isEmpty() && link.steam().status().ready()) {
            context.drawCenteredTextWithShadow(textRenderer, Text.literal("No Steam friends to show."), width / 2, 107, 0xd0d0d0);
        }
        for (int index = 0; index < actions.size(); index++) {
            Row row = rowAt(index);
            if (row == null) break;
            int rowY = ROW_TOP + index * ROW_HEIGHT;
            int textWidth = contentWidth - 114;
            context.drawTextWithShadow(textRenderer, textRenderer.trimToWidth(row.name(), textWidth), left + 2, rowY + 1, 0xffffff);
            context.drawTextWithShadow(textRenderer, row.status(), left + 2, rowY + 11, 0xc0c0c0);
        }
    }
}
