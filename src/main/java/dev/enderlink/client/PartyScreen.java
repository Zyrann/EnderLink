package dev.enderlink.client;

import net.minecraft.client.gui.DrawContext;
import net.minecraft.client.gui.screen.Screen;
import net.minecraft.text.Text;

abstract class PartyScreen extends Screen {
    private final PartyUi.Transition opening = new PartyUi.Transition();
    private final PartyUi.Transition pane = new PartyUi.Transition();
    private int panelLeft, panelTop, panelWidth, panelHeight;
    private int paneLeft, paneTop, paneWidth, paneHeight;
    private boolean drawPanel;

    PartyScreen(Text title) { super(title); }

    @Override
    public void onDisplayed() {
        super.onDisplayed();
        opening.moveTo(0, 0);
        opening.moveTo(1, 180);
        pane.moveTo(1, 0);
    }

    protected final void setPanelBounds(int left, int top, int width, int height) {
        panelLeft = left;
        panelTop = top;
        panelWidth = width;
        panelHeight = height;
    }

    protected final void usePanel(int left, int top, int width, int height) {
        setPanelBounds(left, top, width, height);
        drawPanel = true;
    }

    @Override
    public void renderBackground(DrawContext context, int mouseX, int mouseY, float delta) {
        super.renderBackground(context, mouseX, mouseY, delta);
        if (drawPanel) PartyUi.frame(context, panelLeft, panelTop, panelWidth, panelHeight);
    }

    protected final void revealPane(int left, int top, int width, int height) {
        paneLeft = left;
        paneTop = top;
        paneWidth = width;
        paneHeight = height;
        pane.moveTo(0, 0);
        pane.moveTo(1, 145);
    }

    @Override
    public final void render(DrawContext context, int mouseX, int mouseY, float delta) {
        renderContents(context, mouseX, mouseY, delta);
        fade(context, opening, panelLeft, panelTop, panelWidth, panelHeight, 106);
        fade(context, pane, paneLeft, paneTop, paneWidth, paneHeight, 90);
    }

    protected void renderContents(DrawContext context, int mouseX, int mouseY, float delta) {
        super.render(context, mouseX, mouseY, delta);
    }

    private static void fade(DrawContext context, PartyUi.Transition transition, int x, int y, int width, int height,
                             int maxAlpha) {
        int alpha = Math.round((1 - transition.value()) * maxAlpha);
        if (alpha == 0 || width <= 0 || height <= 0) return;
        context.draw();
        var matrices = context.getMatrices();
        matrices.push();
        try {
            matrices.translate(0, 0, 205);
            context.fill(x, y, x + width, y + height, alpha << 24 | 0x182222);
            context.draw();
        } finally {
            matrices.pop();
        }
    }
}
