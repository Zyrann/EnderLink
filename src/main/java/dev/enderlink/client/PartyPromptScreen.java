package dev.enderlink.client;

import dev.enderlink.steam.SteamService;
import net.minecraft.client.gui.DrawContext;
import net.minecraft.client.gui.screen.Screen;
import net.minecraft.text.Text;

final class PartyPromptScreen extends PartyScreen {
    private final Screen back;
    private final EnderLinkClient link;
    private final SteamService.Notice notice;
    private final boolean request;
    private int left;
    private int top;
    private int panelWidth;

    PartyPromptScreen(Screen back, EnderLinkClient link, SteamService.Notice notice) {
        super(Text.literal(notice.kind() == SteamService.NoticeKind.REQUEST ? "Join request" : "World invitation"));
        this.back = back;
        this.link = link;
        this.notice = notice;
        request = notice.kind() == SteamService.NoticeKind.REQUEST;
    }

    @Override
    protected void init() {
        panelWidth = Math.min(280, width - 20);
        left = (width - panelWidth) / 2;
        top = (height - 121) / 2;
        setPanelBounds(left, top, panelWidth, 121);
        int buttons = (panelWidth - 36) / 2;
        addDrawableChild(PartyUi.button("Decline", left + 14, top + 87, buttons, false,
                () -> link.answer(back, notice, false)));
        addDrawableChild(PartyUi.button(request ? "Approve & invite" : "Join world",
                left + 22 + buttons, top + 87, buttons, true, () -> link.answer(back, notice, true)));
    }

    @Override public void tick() { if (!link.pending(notice)) close(); }
    @Override public void close() { client.setScreen(back); }
    @Override public boolean shouldPause() { return false; }

    @Override
    public void renderBackground(DrawContext context, int mouseX, int mouseY, float delta) {
        super.renderBackground(context, mouseX, mouseY, delta);
        PartyUi.frame(context, left, top, panelWidth, 121);
        context.drawTextWithShadow(textRenderer, getTitle(), left + 14, top + 15, PartyUi.ACCENT);
        context.drawTextWithShadow(textRenderer,
                textRenderer.trimToWidth(notice.name(), panelWidth - 28), left + 14, top + 36, PartyUi.INK);
        var detail = Text.literal(request ? "Wants to join the world you’re sharing." : "Invited you to join their world.");
        int y = top + 53;
        for (var line : textRenderer.wrapLines(detail, panelWidth - 28)) {
            context.drawTextWithShadow(textRenderer, line, left + 14, y, PartyUi.MUTED);
            y += 10;
        }
    }
}
