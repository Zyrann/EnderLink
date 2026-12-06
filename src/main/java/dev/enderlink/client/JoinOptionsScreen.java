package dev.enderlink.client;

import net.minecraft.client.gui.DrawContext;
import net.minecraft.client.gui.screen.Screen;
import net.minecraft.client.gui.widget.ButtonWidget;
import net.minecraft.text.Text;

import java.util.function.Consumer;

final class JoinOptionsScreen extends Screen {
    private final Screen back;
    private final Consumer<Boolean> join;

    JoinOptionsScreen(Screen back, Consumer<Boolean> join) {
        super(Text.literal("Join a friend's world"));
        this.back = back;
        this.join = join;
    }

    @Override
    protected void init() {
        int size = Math.min(180, width - 20);
        int left = (width - size) / 2;
        int y = height / 2 - 22;
        addDrawableChild(ButtonWidget.builder(Text.literal("Join with world packs"), button -> join.accept(true))
                .dimensions(left, y, size, 20).build());
        addDrawableChild(ButtonWidget.builder(Text.literal("Join without world packs"), button -> join.accept(false))
                .dimensions(left, y + 24, size, 20).build());
        addDrawableChild(ButtonWidget.builder(Text.literal("Back"), button -> close())
                .dimensions(left, y + 53, size, 20).build());
    }

    @Override public void close() { client.setScreen(back); }

    @Override
    public void render(DrawContext context, int mouseX, int mouseY, float delta) {
        super.render(context, mouseX, mouseY, delta);
        context.drawCenteredTextWithShadow(textRenderer, getTitle(), width / 2, height / 2 - 47, 0xffffff);
    }
}
