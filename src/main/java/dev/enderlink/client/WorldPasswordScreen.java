package dev.enderlink.client;

import dev.enderlink.world.JoinProtection;
import net.minecraft.client.font.TextRenderer;
import net.minecraft.client.gui.DrawContext;
import net.minecraft.client.gui.screen.Screen;
import net.minecraft.client.gui.widget.TextFieldWidget;
import net.minecraft.text.MutableText;
import net.minecraft.text.OrderedText;
import net.minecraft.text.Style;
import net.minecraft.text.Text;

import java.util.function.Consumer;

final class WorldPasswordScreen extends PartyScreen {
    private final Screen back;
    private final Consumer<String> join;
    private final String reason;
    private PasswordEntry password;
    private int left;
    private int top;
    private int panelWidth;

    WorldPasswordScreen(Screen back, String reason, Consumer<String> join) {
        super(Text.literal("World password"));
        this.back = back;
        this.reason = reason;
        this.join = join;
    }

    @Override
    protected void init() {
        panelWidth = Math.min(290, width - 20);
        left = (width - panelWidth) / 2;
        top = (height - 116) / 2;
        usePanel(left, top, panelWidth, 116);
        int x = left + 14;
        int size = panelWidth - 28;
        String entered = password == null ? "" : password.getText();
        addDrawableChild(new PartyUi.IconButton(PartyUi.Icon.BACK, "Back", x, top + 8, false, this::close));
        password = addDrawableChild(new PasswordEntry(textRenderer, x, top + 57, size, "World password"));
        password.setText(entered);
        var submit = addDrawableChild(PartyUi.socialButton("Join world", x, top + 84, size, true, this::submit));
        submit.active = !entered.isEmpty();
        password.setChangedListener(text -> submit.active = !text.isEmpty());
        setInitialFocus(password);
    }

    private void submit() {
        String entered = password.getText();
        if (entered.isEmpty()) return;
        password.setText("");
        join.accept(entered);
    }

    @Override public void close() { client.setScreen(back); }
    @Override public void removed() { if (password != null) password.setText(""); }

    @Override
    public void renderBackground(DrawContext context, int mouseX, int mouseY, float delta) {
        super.renderBackground(context, mouseX, mouseY, delta);
        context.drawText(textRenderer, getTitle(), left + 46, top + 14, PartyUi.ACCENT, false);
        int y = top + 34;
        for (var line : textRenderer.wrapLines(Text.literal(reason), panelWidth - 28)) {
            context.drawText(textRenderer, line, left + 14, y, PartyUi.MUTED, false);
            y += 10;
        }
    }

    static final class PasswordEntry extends TextFieldWidget {
        PasswordEntry(TextRenderer renderer, int x, int y, int width, String label) {
            super(renderer, x, y, width, 20, Text.literal(label));
            setMaxLength(JoinProtection.MAX_PASSWORD_LENGTH);
            setPlaceholder(Text.literal(label));
            setRenderTextProvider((text, offset) -> OrderedText.styledForwardsVisitedString("•".repeat(text.length()), Style.EMPTY));
        }

        @Override
        protected MutableText getNarrationMessage() {
            return getMessage().copy();
        }

        @Override
        public boolean keyPressed(int keyCode, int scanCode, int modifiers) {
            if (isFocused() && (Screen.isCopy(keyCode) || Screen.isCut(keyCode))) return true;
            return super.keyPressed(keyCode, scanCode, modifiers);
        }
    }
}
