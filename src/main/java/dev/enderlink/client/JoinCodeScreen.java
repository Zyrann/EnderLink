package dev.enderlink.client;

import dev.enderlink.transport.JoinCode;
import net.minecraft.client.gui.DrawContext;
import net.minecraft.client.gui.screen.Screen;
import net.minecraft.text.Text;

final class JoinCodeScreen extends PartyScreen {
    private final Screen back;
    private final EnderLinkClient link;
    private PartyUi.IconField field;
    private String error = "";
    private int left, top, size;

    JoinCodeScreen(Screen back, EnderLinkClient link) {
        super(Text.literal("Join a friend's world"));
        this.back = back;
        this.link = link;
    }

    @Override protected void init() {
        String saved = field == null ? "" : field.getText();
        size = Math.min(320, width - 16);
        left = (width - size) / 2;
        top = height / 2 - 54;
        usePanel(left, top, size, 108);
        field = addDrawableChild(new PartyUi.IconField(textRenderer, left + 12, top + 32, size - 24,
                "Paste your friend's EnderLink code", PartyUi.Icon.SEARCH));
        field.setMaxLength(100);
        field.setText(saved);
        setInitialFocus(field);
        addDrawableChild(PartyUi.socialButton("Join", left + size - 82, top + 74, 70, true, this::join));
        addDrawableChild(new PartyUi.IconButton(PartyUi.Icon.BACK, "Back", left + 12, top + 74, false, this::close));
    }

    private void join() {
        try {
            link.joinCode(back, JoinCode.parse(field.getText()));
        } catch (IllegalArgumentException e) {
            error = e.getMessage();
        }
    }

    @Override protected void renderContents(DrawContext context, int mouseX, int mouseY, float delta) {
        super.renderContents(context, mouseX, mouseY, delta);
        context.drawText(textRenderer, title, left + 12, top + 13, PartyUi.ACCENT, false);
        context.drawText(textRenderer, textRenderer.trimToWidth(error, size - 24), left + 12, top + 57, 0xffe68989, false);
    }

    @Override public void close() { client.setScreen(back); }
}
