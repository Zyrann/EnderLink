package dev.enderlink.client;

import net.minecraft.client.MinecraftClient;
import net.minecraft.client.gui.DrawContext;
import net.minecraft.client.gui.tooltip.Tooltip;
import net.minecraft.client.gui.widget.ButtonWidget;
import net.minecraft.client.gui.widget.TextFieldWidget;
import net.minecraft.client.font.TextRenderer;
import net.minecraft.text.MutableText;
import net.minecraft.text.Text;
import net.minecraft.util.math.ColorHelper;

final class PartyUi {
    static final int INK = 0xffedf5f3;
    static final int MUTED = 0xffa7b9b5;
    static final int ACCENT = 0xff94e2cd;
    static final int ONLINE = 0xff75dcb5;
    static final int RULE = 0xff364a48;
    static final int CARD = 0xff242e2e;
    static final int CARD_HOVER = 0xff344342;
    static final int CARD_SELECTED = 0xff284c46;
    static final int TEAL = 0xff75c8b5;
    static final int COMPACT_TITLE_WIDTH = 24;
    static final int WIDE_TITLE_WIDTH = 68;
    private static final int TITLE_ICON_WIDTH = 12;
    private static final int TITLE_ICON_GAP = 4;

    private PartyUi() {}

    static void frame(DrawContext context, int left, int top, int width, int height) {
        context.fill(left - 3, top + 3, left + width + 3, top + height + 5, 0x9c080e0d);
        context.fill(left, top, left + width, top + height, RULE);
        context.fillGradient(left + 1, top + 1, left + width - 1, top + height - 1, 0xff202a2a, 0xff151d1e);
        context.fill(left + 1, top, left + width - 1, top + 2, TEAL);
    }

    static ButtonWidget button(String label, int x, int y, int width, boolean primary, Runnable action) {
        return new Button(label, x, y, width, primary, action);
    }

    static ButtonWidget button(Text label, int x, int y, int width, boolean primary, ButtonWidget.PressAction action) {
        return new Button(label, x, y, width, primary, action);
    }

    static ButtonWidget socialButton(String label, int x, int y, int width, boolean primary, Runnable action) {
        return new Button(label, x, y, width, primary, action) {
            @Override void drawLabel(DrawContext context, int color) {
                super.drawLabel(context, active ? ACCENT : MUTED);
            }
        };
    }

    static Text socialText(String label) { return Text.literal(label).withColor(ACCENT & 0xffffff); }

    static final class Transition {
        private float from, target;
        private long started, duration;

        void moveTo(float target, int milliseconds) {
            if (duration != 0 && this.target == target && milliseconds != 0) return;
            long now = System.nanoTime();
            from = valueAt(now);
            this.target = target;
            started = now;
            duration = milliseconds * 1_000_000L;
        }

        float value() { return valueAt(System.nanoTime()); }

        private float valueAt(long now) {
            if (duration == 0 || from == target) return target;
            float time = Math.clamp((float) (now - started) / duration, 0, 1);
            return from + (target - from) * time * time * (3 - 2 * time);
        }
    }

    static final class Toggle extends Button {
        static final int WIDTH = 23;
        private final String label;
        private boolean on;
        private final Transition slide = new Transition();

        Toggle(String label, int x, int y, boolean on, Runnable action) {
            super(label, x, y, WIDTH, false, action);
            this.label = label;
            this.on = on;
            slide.moveTo(on ? 1 : 0, 0);
            updateLabel();
        }

        void setOn(boolean on) {
            if (on == this.on) return;
            this.on = on;
            slide.moveTo(on ? 1 : 0, 180);
            updateLabel();
        }

        private void updateLabel() {
            setMessage(Text.literal(label + (on ? ": On" : ": Off")));
            setTooltip(Tooltip.of(getMessage()));
        }

        @Override
        protected void renderWidget(DrawContext context, int mouseX, int mouseY, float delta) {
            int x = getX();
            int y = getY() + 5;
            float progress = slide.value();
            capsule(context, x, y - 1, WIDTH, 12, active && (isHovered() || isFocused()) ? ACCENT
                    : ColorHelper.Argb.lerp(progress, 0xff536a67, TEAL));
            capsule(context, x + 1, y, WIDTH - 2, 10, ColorHelper.Argb.lerp(progress, 0xff152020, 0xff2c6358));
            int thumb = x + 3 + Math.round(progress * (WIDTH - 13));
            capsule(context, thumb, y + 2, 7, 7, 0xff132523);
            capsule(context, thumb, y + 1, 7, 7, ColorHelper.Argb.lerp(progress, MUTED, ACCENT));
        }

        private static void capsule(DrawContext context, int x, int y, int width, int height, int color) {
            context.fill(x + 2, y, x + width - 2, y + height, color);
            context.fill(x + 1, y + 1, x + 2, y + height - 1, color);
            context.fill(x + width - 2, y + 1, x + width - 1, y + height - 1, color);
            context.fill(x, y + 2, x + 1, y + height - 2, color);
            context.fill(x + width - 1, y + 2, x + width, y + height - 2, color);
        }
    }

    static final class TabButton extends Button {
        private final boolean selected;

        TabButton(String label, int x, int y, int width, boolean selected, Runnable action) {
            super(label, x, y, width, selected, action);
            this.selected = selected;
        }

        @Override
        protected void renderWidget(DrawContext context, int mouseX, int mouseY, float delta) {
            super.renderWidget(context, mouseX, mouseY, delta);
            if (selected) {
                int underline = getY() + getHeight() - 3;
                context.fill(getX() + 4, underline, getX() + getWidth() - 4, underline + 2, ACCENT);
            }
        }

        @Override void drawLabel(DrawContext context, int color) {
            super.drawLabel(context, selected ? ACCENT : MUTED);
        }

        @Override
        protected MutableText getNarrationMessage() {
            var narration = super.getNarrationMessage();
            return selected ? narration.append(", selected") : narration;
        }
    }

    enum Icon {
        HOST("00011111000", "01100100110", "01001010010", "10001010001", "11111111111",
                "10001010001", "10001010001", "01001010010", "01100100110", "00011111000"),
        FRIENDS("000110000000", "001001001100", "001001010010", "000110010010", "000000001100",
                "001111000000", "010000101110", "100000110001", "100000100001", "111111101111"),
        BACK("0000100000", "0001000000", "0010000000", "0100000000", "1111111111",
                "0100000000", "0010000000", "0001000000", "0000100000"),
        MUTE("0000010000000", "0000110000000", "0001010000000", "1110010001001",
                "1000010000110", "1000010000110", "1110010001001", "0001010000000",
                "0000110000000", "0000010000000"),
        UNMUTE("0000010000000", "0000110000100", "0001010000010", "1110010010001",
                "1000010001001", "1000010001001", "1110010010001", "0001010000010",
                "0000110000100", "0000010000000"),
        SEND("0000000000111", "0000000111001", "0000111001010", "0111000010010",
                "1000000100010", "0111001000100", "0000110000100", "0000101001000",
                "0000100111000", "0000110000000"),
        SEARCH("0011100000", "0100010000", "1000001000", "1000001000", "1000001000",
                "0100010000", "0011101000", "0000000100", "0000000010", "0000000001"),
        MESSAGE("01111111110", "10000000001", "10000000001", "10101010101", "10000000001",
                "10000000001", "10111111110", "11000000000", "10000000000"),
        PLUS("00100", "00100", "11111", "00100", "00100"),
        MINUS("11111"),
        CROWN("000010000", "100010001", "110111011", "111111111", "011111110", "011111110", "000000000", "011111110"),
        WORLD_CONTROLS("00010001000", "00111111100", "01111011110", "00110001100", "11010001011",
                "11010001011", "00110001100", "01111011110", "00111111100", "00010001000"),
        CLOSE("100000001", "010000010", "001000100", "000101000", "000010000",
                "000101000", "001000100", "010000010", "100000001"),
        FOLDER("01110000000", "10001000000", "10000111110", "10000000001", "11111111111",
                "10000000001", "10000000001", "10000000001", "01111111110");

        private final String[] pixels;
        private final int opticalShiftX;
        private final int opticalShiftY;

        Icon(String... pixels) {
            this.pixels = pixels;
            int ink = 0;
            int sumX = 0;
            int sumY = 0;
            for (int y = 0; y < pixels.length; y++) {
                for (int x = 0; x < pixels[y].length(); x++) {
                    if (pixels[y].charAt(x) == '1') {
                        ink++;
                        sumX += x;
                        sumY += y;
                    }
                }
            }
            opticalShiftX = Math.round((width() - 1) / 2.0f - (float) sumX / ink);
            opticalShiftY = Math.round((height() - 1) / 2.0f - (float) sumY / ink);
        }

        int width() { return pixels[0].length(); }
        int height() { return pixels.length; }

        void render(DrawContext context, int x, int y, int color) {
            for (int row = 0; row < pixels.length; row++) {
                String line = pixels[row];
                for (int from = line.indexOf('1'); from >= 0; from = line.indexOf('1', from)) {
                    int end = line.indexOf('0', from);
                    if (end < 0) end = line.length();
                    context.fill(x + from, y + row, x + end, y + row + 1, color);
                    from = end;
                }
            }
        }
    }

    static final class IconButton extends Button {
        private Icon icon;

        IconButton(Icon icon, String label, int x, int y, boolean primary, Runnable action) {
            super(label, x, y, 24, primary, action);
            setIcon(icon, label);
        }

        void setIcon(Icon icon, String label) {
            if (this.icon == icon && getMessage().getString().equals(label)) return;
            this.icon = icon;
            setMessage(Text.literal(label));
            setTooltip(Tooltip.of(getMessage()));
        }

        @Override void drawLabel(DrawContext context, int color) {
            icon.render(context, getX() + (getWidth() - icon.width()) / 2, getY() + (getHeight() - icon.height()) / 2,
                    active ? ACCENT : MUTED);
        }
    }

    static final class IconField extends TextFieldWidget {
        private static final int ICON_INSET = 20;
        private final Icon icon;

        IconField(TextRenderer renderer, int x, int y, int width, String label, Icon icon) {
            super(renderer, x + ICON_INSET, y + 6, width - ICON_INSET - 4, 13, Text.literal(label));
            this.icon = icon;
            setDrawsBackground(false);
            setPlaceholder(socialText(label));
            setEditableColor(ACCENT);
        }

        @Override public void renderWidget(DrawContext context, int mouseX, int mouseY, float delta) {
            int x = getX() - ICON_INSET;
            int y = getY() - 6;
            int right = getX() + getWidth() + 4;
            context.fill(x, y, right, y + 20, isFocused() ? TEAL : RULE);
            context.fill(x + 1, y + 1, right - 1, y + 19, CARD);
            icon.render(context, x + (ICON_INSET - icon.width()) / 2, y + (20 - icon.height()) / 2,
                    isFocused() ? ACCENT : MUTED);
            super.renderWidget(context, mouseX, mouseY, delta);
        }

        @Override public boolean mouseClicked(double x, double y, int button) {
            if (x >= getX() - ICON_INSET && x < getX() + getWidth() + 4
                    && y >= getY() - 6 && y < getY() + 14) {
                return super.mouseClicked(Math.clamp(x, getX(), getX() + getWidth() - 1),
                        Math.clamp(y, getY(), getY() + getHeight() - 1), button);
            }
            return false;
        }
    }

    enum TitleAction {
        HOST("Host", Icon.HOST), FRIENDS("Friends", Icon.FRIENDS);

        private final String label;
        private final Icon icon;

        TitleAction(String label, Icon icon) {
            this.label = label;
            this.icon = icon;
        }
    }

    static ButtonWidget titleButton(TitleAction kind, Runnable action) {
        return new TitleButton(kind, action);
    }

    static int titleIconX(int left, int buttonWidth, int labelWidth) {
        int contentWidth = TITLE_ICON_WIDTH;
        if (buttonWidth > COMPACT_TITLE_WIDTH) contentWidth += TITLE_ICON_GAP + labelWidth;
        return left + (buttonWidth - contentWidth) / 2;
    }

    private static class Button extends ButtonWidget {
        private final boolean primary;
        private final Transition focus = new Transition();

        Button(String label, int x, int y, int width, boolean primary, Runnable action) {
            this(Text.literal(label), x, y, width, primary, ignored -> action.run());
        }

        Button(Text label, int x, int y, int width, boolean primary, PressAction action) {
            super(x, y, width, 20, label, action, DEFAULT_NARRATION_SUPPLIER);
            this.primary = primary;
        }

        @Override
        protected void renderWidget(DrawContext context, int mouseX, int mouseY, float delta) {
            int x = getX();
            int y = getY();
            int right = x + getWidth();
            int bottom = y + getHeight();
            focus.moveTo(active && (isHovered() || isFocused()) ? 1 : 0, 100);
            float highlight = focus.value();
            int outline = !active ? RULE : ColorHelper.Argb.lerp(highlight, primary ? TEAL : 0xff536a67, ACCENT);
            int face = !active ? CARD : primary ? ColorHelper.Argb.lerp(highlight, 0xff275b52, 0xff326e64)
                    : ColorHelper.Argb.lerp(highlight, 0xff2b3737, CARD_HOVER);
            float bevel = active ? 1.0f : 0.5f;
            int light = ColorHelper.Argb.lerp(0.37f * bevel, face, ACCENT);
            int leftEdge = ColorHelper.Argb.lerp(0.20f * bevel, face, ACCENT);
            int shade = ColorHelper.Argb.lerp(0.44f * bevel, face, 0xff0d1617);
            int base = ColorHelper.Argb.lerp(0.63f * bevel, face, 0xff0d1617);
            context.fill(x, y, right, bottom, outline);
            context.fillGradient(x + 1, y + 1, right - 1, bottom - 1,
                    ColorHelper.Argb.lerp(0.12f * bevel, face, ACCENT), face);
            context.fill(x + 1, y + 2, x + 2, bottom - 3, leftEdge);
            context.fill(right - 2, y + 2, right - 1, bottom - 3, shade);
            context.fill(x + 1, y + 1, right - 1, y + 2, light);
            context.fill(x + 1, bottom - 3, right - 1, bottom - 1, base);
            drawLabel(context, active ? INK : MUTED);
        }

        void drawLabel(DrawContext context, int color) {
            var renderer = MinecraftClient.getInstance().textRenderer;
            int x = getX() + (getWidth() - renderer.getWidth(getMessage())) / 2;
            int y = getY() + (getHeight() - renderer.fontHeight) / 2;
            context.drawText(renderer, getMessage(), x, y, color, false);
        }
    }

    private static final class TitleButton extends Button {
        private final TitleAction kind;

        TitleButton(TitleAction kind, Runnable action) {
            super(kind.label, 0, 0, COMPACT_TITLE_WIDTH, false, action);
            this.kind = kind;
            setTooltip(Tooltip.of(getMessage()));
        }

        @Override
        void drawLabel(DrawContext context, int color) {
            boolean compact = getWidth() <= COMPACT_TITLE_WIDTH;
            var renderer = MinecraftClient.getInstance().textRenderer;
            int x = titleIconX(getX(), getWidth(), renderer.getWidth(getMessage()));
            int accent = active ? ACCENT : MUTED;
            if (!compact) {
                int textY = getY() + (getHeight() - renderer.fontHeight) / 2;
                context.drawText(renderer, getMessage(), x + TITLE_ICON_WIDTH + TITLE_ICON_GAP, textY, accent, false);
            }
            kind.icon.render(context, x + kind.icon.opticalShiftX,
                    getY() + (getHeight() - kind.icon.height()) / 2 + kind.icon.opticalShiftY, accent);
        }
    }
}
