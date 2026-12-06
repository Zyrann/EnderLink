package dev.enderlink.client;

import dev.enderlink.steam.SteamService;
import dev.enderlink.steam.SteamLibraries;
import net.minecraft.client.gui.DrawContext;
import net.minecraft.client.gui.screen.ConfirmLinkScreen;
import net.minecraft.client.gui.screen.Screen;
import net.minecraft.client.gui.widget.ButtonWidget;
import net.minecraft.client.toast.SystemToast;
import net.minecraft.text.Text;

final class SteamSetupScreen extends Screen {
    private static final SystemToast.Type READY = new SystemToast.Type();
    private final Screen back;
    private final SteamService steam;
    private ButtonWidget retry;
    private final boolean supported = SteamLibraries.supportedPlatform();

    SteamSetupScreen(Screen back, SteamService steam) {
        super(Text.literal("EnderLink Steam setup"));
        this.back = back;
        this.steam = steam;
    }

    @Override
    protected void init() {
        int x = width / 2 - 100;
        int y = height / 2 + 8;
        retry = addDrawableChild(ButtonWidget.builder(Text.literal("Retry"), button -> steam.start())
                .dimensions(x, y, 98, 20).build());
        var download = addDrawableChild(ButtonWidget.builder(Text.literal("Download Steam"), button ->
                ConfirmLinkScreen.open(this, "https://store.steampowered.com/about/"))
                .dimensions(x + 102, y, 98, 20).build());
        retry.visible = supported;
        download.visible = supported;
        addDrawableChild(ButtonWidget.builder(Text.literal("Back"), button -> close())
                .dimensions(x, y + 24, 200, 20).build());
    }

    @Override
    public void tick() {
        var state = steam.status();
        retry.active = !state.checking();
        if (state.ready()) {
            SystemToast.show(client.getToastManager(), READY, Text.literal("EnderLink"), Text.literal(state.message()));
            close();
        }
    }

    @Override public void close() { client.setScreen(back); }

    @Override
    public void render(DrawContext context, int mouseX, int mouseY, float delta) {
        super.render(context, mouseX, mouseY, delta);
        context.drawCenteredTextWithShadow(textRenderer, getTitle(), width / 2, height / 2 - 53, 0xffffff);
        var lines = textRenderer.wrapLines(Text.literal(steam.status().message()), Math.min(350, width - 30));
        int y = height / 2 - 36;
        for (var line : lines) {
            context.drawCenteredTextWithShadow(textRenderer, line, width / 2, y, 0xe0e0e0);
            y += 10;
        }
    }
}
