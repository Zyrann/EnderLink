package dev.enderlink.client;

import net.minecraft.client.gui.DrawContext;
import net.minecraft.client.gui.screen.Screen;
import net.minecraft.client.gui.widget.ButtonWidget;
import net.minecraft.text.Text;

import java.nio.file.Path;
import java.util.Set;

final class PartySessionScreen extends PartyScreen {
    private final Screen back;
    private final PartySession party;
    private final SteamServiceAccess tools;
    private final Set<Long> members;
    private final Path world;
    private ButtonWidget ready, ping;
    private int left, top, panelWidth;

    record SteamServiceAccess(Runnable dashboard, Runnable pass) {}

    PartySessionScreen(Screen back, PartySession party, Set<Long> members, Path world, SteamServiceAccess tools) {
        super(Text.literal("Session tools"));
        this.back = back;
        this.party = party;
        this.members = Set.copyOf(members);
        this.world = world;
        this.tools = tools;
    }

    @Override
    protected void init() {
        panelWidth = Math.min(362, width - 16);
        int panelHeight = Math.min(246, height - 12);
        left = (width - panelWidth) / 2;
        top = (height - panelHeight) / 2;
        usePanel(left, top, panelWidth, panelHeight);
        addDrawableChild(new PartyUi.IconButton(PartyUi.Icon.BACK, "Back", left + 10, top + 8, false, this::close));
        int action = (panelWidth - 28) / 2;
        ready = addDrawableChild(PartyUi.socialButton("Ready check", left + 10, top + 39, action, true,
                () -> party.start(members, false)));
        ping = addDrawableChild(PartyUi.socialButton("Find best host", left + 18 + action, top + 39, action, false,
                () -> party.start(members, true)));
        addDrawableChild(PartyUi.socialButton("Backup settings", left + 10, top + 64, action, false,
                () -> client.setScreen(new BackupSettingsScreen(this, world))));
        addDrawableChild(PartyUi.socialButton("Network dashboard", left + 18 + action, top + 64, action, false,
                tools.dashboard()));
        if (tools.pass() != null) {
            addDrawableChild(PartyUi.socialButton("Pass hosting", left + 10, top + 89, action, false, tools.pass()));
        }
        tick();
    }

    @Override public void tick() {
        party.view();
        ready.active = !party.running();
        ping.active = !party.running();
    }

    @Override
    public void renderBackground(DrawContext context, int mouseX, int mouseY, float delta) {
        super.renderBackground(context, mouseX, mouseY, delta);
        context.drawText(textRenderer, title, left + 42, top + 14, PartyUi.ACCENT, false);
        var view = party.view();
        int y = top + (tools.pass() == null ? 92 : 117);
        for (var line : textRenderer.wrapLines(Text.literal(view.message()), panelWidth - 22)) {
            context.drawText(textRenderer, line, left + 10, y, PartyUi.ACCENT, false);
            y += 10;
        }
        int bottom = Math.min(height - 12, top + 240);
        for (String row : view.rows()) {
            if (y + 11 > bottom) break;
            context.drawText(textRenderer, textRenderer.trimToWidth(row, panelWidth - 22),
                    left + 10, y, PartyUi.MUTED, false);
            y += 11;
        }
    }

    @Override public void close() { client.setScreen(back); }
    @Override public boolean shouldPause() { return false; }
}
