package dev.enderlink.client;

import dev.enderlink.steam.SteamService;
import net.minecraft.client.gui.DrawContext;
import net.minecraft.client.gui.screen.DisconnectedScreen;
import net.minecraft.client.gui.screen.Screen;
import net.minecraft.client.gui.widget.ButtonWidget;
import net.minecraft.network.ClientConnection;
import net.minecraft.text.Text;

import java.util.concurrent.TimeUnit;

final class JoiningScreen extends Screen {
    private final Screen back;
    private final long deadline = System.nanoTime() + TimeUnit.SECONDS.toNanos(30);
    private volatile Text status = Text.literal("Connecting through Steam…");
    private ClientConnection connection;
    private volatile boolean cancelled;
    private Runnable cancelJoin = () -> {};

    JoiningScreen(Screen back) {
        super(Text.literal("Joining a friend's world"));
        this.back = back;
    }

    void join(SteamService steam, long peer, long token) {
        var minecraft = client;
        cancelJoin = steam.join(peer, token, stream -> {
            if (cancelled) {
                stream.close();
                return;
            }
            MinecraftPeers.connect(steam.loop(), stream, minecraft, back, text -> status = text,
                    connected -> minecraft.execute(() -> {
                        if (cancelled || minecraft.currentScreen != this) connected.disconnect(Text.literal("Join cancelled."));
                        else connection = connected;
                    }), this::fail);
        }, this::fail);
    }

    private void fail(String reason) {
        client.execute(() -> {
            if (cancelled || client.currentScreen != this) return;
            cancelled = true;
            cancelJoin.run();
            client.setScreen(new DisconnectedScreen(back, Text.literal("Could not join"), Text.literal(reason)));
        });
    }

    @Override
    protected void init() {
        addDrawableChild(ButtonWidget.builder(Text.literal("Cancel"), button -> close())
                .dimensions(width / 2 - 75, height / 2 + 30, 150, 20).build());
    }

    @Override
    public void tick() {
        if (connection != null) {
            if (connection.isOpen()) connection.tick();
            else connection.handleDisconnection();
        } else if (System.nanoTime() - deadline >= 0) {
            fail("The host didn't answer in time. Check that their world is still open.");
        }
    }

    @Override
    public void close() {
        cancelled = true;
        cancelJoin.run();
        if (connection != null) connection.disconnect(Text.literal("Join cancelled."));
        client.setScreen(back);
    }

    @Override
    public void render(DrawContext context, int mouseX, int mouseY, float delta) {
        super.render(context, mouseX, mouseY, delta);
        context.drawCenteredTextWithShadow(textRenderer, getTitle(), width / 2, height / 2 - 20, 0xffffff);
        context.drawCenteredTextWithShadow(textRenderer, status, width / 2, height / 2, 0xffffff);
    }
}
