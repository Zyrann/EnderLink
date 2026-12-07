package dev.enderlink.client;

import dev.enderlink.steam.SteamService;
import dev.enderlink.steam.SteamLibraries;
import net.minecraft.client.gui.DrawContext;
import net.minecraft.client.gui.screen.ConfirmLinkScreen;
import net.minecraft.client.gui.screen.Screen;
import net.minecraft.client.gui.widget.ButtonWidget;
import net.minecraft.client.toast.SystemToast;
import net.minecraft.text.Text;

final class SteamSetupScreen extends PartyScreen {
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
        int size = Math.min(width - 16, 382);
        usePanel((width - size) / 2, Math.max(2, height / 2 - 68), size, 128);
        int x = width / 2 - 100;
        int y = height / 2 + 8;
        retry = addDrawableChild(PartyUi.button("Retry", x, y, 98, true, steam::start));
        var download = addDrawableChild(PartyUi.button("Download Steam", x + 102, y, 98, false,
                () -> ConfirmLinkScreen.open(this, "https://store.steampowered.com/about/")));
        retry.visible = supported;
        download.visible = supported;
        addDrawableChild(PartyUi.button("Back", x, y + 24, 200, false, this::close));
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
    protected void renderContents(DrawContext context, int mouseX, int mouseY, float delta) {
        super.renderContents(context, mouseX, mouseY, delta);
        context.drawCenteredTextWithShadow(textRenderer, getTitle(), width / 2, height / 2 - 53, 0xffffff);
        var lines = textRenderer.wrapLines(Text.literal(steam.status().message()), Math.min(350, width - 30));
        int y = height / 2 - 36;
        for (var line : lines) {
            context.drawCenteredTextWithShadow(textRenderer, line, width / 2, y, 0xe0e0e0);
            y += 10;
        }
    }
}
