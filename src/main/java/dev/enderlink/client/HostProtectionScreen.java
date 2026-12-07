package dev.enderlink.client;

import dev.enderlink.world.JoinProtection;
import dev.enderlink.world.JoinProtection.Mode;
import net.minecraft.client.gui.DrawContext;
import net.minecraft.client.gui.screen.Screen;
import net.minecraft.client.gui.widget.ButtonWidget;
import net.minecraft.client.gui.widget.TextFieldWidget;
import net.minecraft.text.Text;

import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.function.Consumer;

final class HostProtectionScreen extends PartyScreen {
    private final Screen back;
    private final JoinProtection current;
    private final Consumer<JoinProtection> save;
    private final List<Long> whitelist;
    private Mode mode;
    private boolean allowOffline;
    private boolean clearPassword;
    private int selected;
    private int top;
    private int left;
    private int contentWidth;
    private String message = "";
    private TextFieldWidget steamId;
    private WorldPasswordScreen.PasswordEntry password;
    private ButtonWidget previousId;
    private ButtonWidget nextId;
    private ButtonWidget removeId;
    private ButtonWidget clear;

    HostProtectionScreen(Screen back, JoinProtection current, Consumer<JoinProtection> save) {
        super(Text.literal("World join protection"));
        this.back = back;
        this.current = current;
        this.save = save;
        mode = current.mode();
        allowOffline = current.allowOffline();
        whitelist = new ArrayList<>(current.whitelist());
        whitelist.sort(Long::compareUnsigned);
    }

    @Override
    protected void init() {
        contentWidth = Math.min(302, width - 20);
        left = (width - contentWidth) / 2;
        top = Math.max(8, (height - 204) / 2);
        usePanel(left - 6, top - 5, contentWidth + 12, 208);
        String enteredId = steamId == null ? "" : steamId.getText();
        String enteredPassword = password == null ? "" : password.getText();
        addDrawableChild(PartyUi.button(Text.literal(modeLabel()), left, top + 14, contentWidth, false, button -> {
            Mode[] choices = Mode.values();
            mode = choices[(mode.ordinal() + 1) % choices.length];
            button.setMessage(Text.literal(modeLabel()));
        }));

        steamId = addDrawableChild(new TextFieldWidget(textRenderer, left, top + 57, contentWidth - 52, 20,
                Text.literal("SteamID64 to whitelist")));
        steamId.setMaxLength(20);
        steamId.setPlaceholder(Text.literal("SteamID64 to whitelist"));
        steamId.setText(enteredId);
        button("Add", left + contentWidth - 48, top + 57, 48, this::addId);

        previousId = button("<", left, top + 80, 20, () -> { selected--; refresh(); });
        nextId = button(">", left + contentWidth - 76, top + 80, 20, () -> { selected++; refresh(); });
        removeId = button("Remove", left + contentWidth - 52, top + 80, 52, () -> {
            whitelist.remove(selected);
            message = "";
            refresh();
        });

        password = addDrawableChild(new WorldPasswordScreen.PasswordEntry(textRenderer, left, top + 105, contentWidth - 88,
                "New password (optional)"));
        password.setText(enteredPassword);
        password.setChangedListener(text -> {
            if (!text.isEmpty()) clearPassword = false;
            refresh();
        });
        clear = button("Clear password", left + contentWidth - 84, top + 105, 84, () -> {
            clearPassword = true;
            password.setText("");
            refresh();
        });
        addDrawableChild(PartyUi.button(Text.literal(offlineLabel()), left, top + 129, contentWidth, false, button -> {
            allowOffline = !allowOffline;
            button.setMessage(Text.literal(offlineLabel()));
        }));
        int half = (contentWidth - 4) / 2;
        button("Save", left, top + 177, half, this::save);
        button("Cancel", left + contentWidth - half, top + 177, half, this::close);
        refresh();
    }

    private ButtonWidget button(String label, int x, int y, int width, Runnable action) {
        return addDrawableChild(PartyUi.button(label, x, y, width, false, action));
    }

    private void addId() {
        long id;
        try {
            String value = steamId.getText().strip();
            id = Long.parseUnsignedLong(value);
            if (id == 0 || !Long.toUnsignedString(id).equals(value)) throw new NumberFormatException();
        } catch (NumberFormatException invalid) {
            message = "Enter a SteamID64 as digits.";
            return;
        }
        int index = whitelist.indexOf(id);
        if (index >= 0) {
            selected = index;
            message = "This Steam account is already on the whitelist.";
        } else if (whitelist.size() >= JoinProtection.MAX_WHITELIST_SIZE) {
            message = "The whitelist is full.";
        } else {
            whitelist.add(id);
            selected = whitelist.size() - 1;
            steamId.setText("");
            message = "";
        }
        refresh();
    }

    private void refresh() {
        selected = Math.clamp(selected, 0, Math.max(0, whitelist.size() - 1));
        previousId.active = selected > 0;
        nextId.active = selected + 1 < whitelist.size();
        removeId.active = !whitelist.isEmpty();
        if (clear != null) clear.active = current.hasPassword() && !clearPassword || !password.getText().isEmpty();
    }

    private void save() {
        if (!steamId.getText().isBlank()) {
            message = "Select Add to save the SteamID64, or clear the field.";
            return;
        }
        JoinProtection settings = current.withSettings(mode, new HashSet<>(whitelist), allowOffline);
        String entered = password.getText();
        if (clearPassword || !entered.isEmpty()) settings = settings.withPassword(entered);
        password.setText("");
        save.accept(settings);
    }

    private String modeLabel() {
        return switch (mode) {
            case FRIENDS_ONLY -> "Access: Steam friends only";
            case INVITE_ONLY -> "Access: Steam invite only";
            case STEAM_WHITELIST -> "Access: Steam whitelist";
            case MEMBERS_ONLY -> "Access: World members";
        };
    }

    private String offlineLabel() {
        return "Allow offline Minecraft guests: " + (allowOffline ? "On" : "Off");
    }

    @Override public void close() { client.setScreen(back); }
    @Override public void removed() { if (password != null) password.setText(""); }
    @Override public boolean shouldPause() { return false; }

    @Override
    protected void renderContents(DrawContext context, int mouseX, int mouseY, float delta) {
        super.renderContents(context, mouseX, mouseY, delta);
        context.drawCenteredTextWithShadow(textRenderer, getTitle(), width / 2, top, 0xffffff);
        String access = switch (mode) {
            case FRIENDS_ONLY -> "Invite a Steam friend or approve their request.";
            case INVITE_ONLY -> "Send invites to guests you want to admit.";
            case STEAM_WHITELIST -> "Only approved Steam friends on this list can join.";
            case MEMBERS_ONLY -> "Listed Steam friends can join whenever this world is shared.";
        };
        var lines = textRenderer.wrapLines(Text.literal(access), contentWidth);
        for (int index = 0; index < Math.min(2, lines.size()); index++) {
            context.drawCenteredTextWithShadow(textRenderer, lines.get(index), width / 2, top + 37 + index * 9, 0xd0d0d0);
        }
        String selectedId = whitelist.isEmpty() ? "Whitelist is empty" : Long.toUnsignedString(whitelist.get(selected))
                + " (" + (selected + 1) + "/" + whitelist.size() + ")";
        context.drawCenteredTextWithShadow(textRenderer, textRenderer.trimToWidth(selectedId, contentWidth - 104),
                left + 24 + (contentWidth - 104) / 2, top + 86, 0xd0d0d0);
        String status = message.isEmpty()
                ? !password.getText().isEmpty() ? "A new password will be saved."
                : clearPassword ? "The password will be cleared."
                : current.hasPassword() ? "The existing password will be kept." : "No password set."
                : message;
        var statusLines = textRenderer.wrapLines(Text.literal(status), contentWidth);
        for (int index = 0; index < Math.min(2, statusLines.size()); index++) {
            context.drawCenteredTextWithShadow(textRenderer, statusLines.get(index), width / 2, top + 154 + index * 9, 0xd0d0d0);
        }
    }
}
