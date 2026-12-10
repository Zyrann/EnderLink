package dev.enderlink.client;

import net.minecraft.client.gui.DrawContext;
import net.minecraft.client.gui.screen.TitleScreen;
import net.minecraft.client.gui.widget.ButtonWidget;
import net.minecraft.text.Text;

final class HostPassStatusScreen extends PartyScreen {
    private String status = "Saving the original world…";
    private boolean finished;
    private ButtonWidget back;
    private int left, top, panelWidth;

    HostPassStatusScreen() { super(Text.literal("World handoff")); }

    void update(String status, boolean finished) {
        if (this.finished) return;
        this.status = status;
        this.finished = finished;
        if (back != null) back.setMessage(Text.literal(finished ? "Done" : "Hide"));
    }

    @Override protected void init() {
        panelWidth = Math.min(320, width - 16);
        left = (width - panelWidth) / 2;
        top = (height - 112) / 2;
        usePanel(left, top, panelWidth, 112);
        back = addDrawableChild(PartyUi.button(finished ? "Done" : "Hide", width / 2 - 42,
                top + 82, 84, false, this::close));
    }

    @Override protected void renderContents(DrawContext context, int mouseX, int mouseY, float delta) {
        super.renderContents(context, mouseX, mouseY, delta);
        context.drawText(textRenderer, title, left + 12, top + 14, PartyUi.ACCENT, false);
        int y = top + 36;
        for (var line : textRenderer.wrapLines(Text.literal(status), panelWidth - 24)) {
            context.drawText(textRenderer, line, left + 12, y, PartyUi.INK, false);
            y += 11;
        }
    }

    @Override public void close() { client.setScreen(new TitleScreen()); }
}
