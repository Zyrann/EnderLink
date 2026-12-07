package dev.enderlink.client;

import dev.enderlink.steam.SteamService;
import net.minecraft.client.gui.DrawContext;
import net.minecraft.client.MinecraftClient;
import net.minecraft.client.gui.screen.ConfirmScreen;
import net.minecraft.client.gui.screen.DisconnectedScreen;
import net.minecraft.client.gui.screen.Screen;
import net.minecraft.network.ClientConnection;
import net.minecraft.text.Text;

import java.util.concurrent.TimeUnit;
import java.util.concurrent.CompletableFuture;
import java.io.IOException;

final class JoiningScreen extends PartyScreen {
    private final Screen back;
    private volatile long deadline = System.nanoTime() + TimeUnit.SECONDS.toNanos(60);
    private final ClientWorldFiles worldFiles;
    private volatile Text status = Text.literal("Connecting through Steam…");
    private ClientConnection connection;
    private volatile boolean cancelled;
    private Runnable cancelJoin = () -> {};

    JoiningScreen(Screen back, ClientWorldFiles worldFiles) {
        super(Text.literal("Joining a friend's world"));
        this.back = back;
        this.worldFiles = worldFiles;
    }

    static void connect(MinecraftClient client, Screen back, ClientWorldFiles worldFiles,
                        SteamService steam, long peer, Boolean acceptPacks, String password) {
        var joining = new JoiningScreen(back, worldFiles);
        client.setScreen(joining);
        joining.join(steam, peer, acceptPacks, password);
    }

    private void join(SteamService steam, long peer, Boolean acceptPacks, String password) {
        var minecraft = client;
        status = Text.literal("Checking installed mods…");
        CompletableFuture.runAsync(() -> {
            try {
                var local = Compatibility.capture(false);
                minecraft.execute(() -> {
                    if (cancelled || minecraft.currentScreen != this) return;
                    status = Text.literal("Connecting through Steam…");
                    cancelJoin = steam.join(peer, password, stream -> {
                        if (cancelled) {
                            stream.close();
                            return;
                        }
                        deadline = System.nanoTime() + TimeUnit.MINUTES.toNanos(4);
                        status = Text.literal("Checking compatibility with the host…");
                        var hello = new JoinPreflight.Offer(local, Boolean.TRUE.equals(acceptPacks),
                                acceptPacks == null, WorldSharing.NO_PACKS);
                        JoinPreflight.run(steam.loop(), stream, hello, false, offer -> {
                            var comparison = offer.manifest().compare(local);
                            if (!comparison.ok()) {
                                stream.close();
                                if (comparison.problem() != null) fail(comparison.message());
                                else minecraft.execute(() -> review(comparison, local.minecraft()));
                                return;
                            }
                            if (offer.packPrompt()) {
                                stream.close();
                                minecraft.execute(() -> {
                                    if (!showPrompt()) return;
                                    minecraft.setScreen(new ConfirmScreen(choice ->
                                            connect(minecraft, back, worldFiles, steam, peer, choice, password),
                                            Text.literal("Use this world's resource packs?"),
                                            Text.literal("These packs apply only while you are connected to this world."),
                                            Text.literal("Use packs"), Text.literal("Skip packs")));
                                });
                                return;
                            }
                            if (offer.archive().length != 0) status = Text.literal("Preparing this world's resource packs…");
                            CompletableFuture.runAsync(() -> {
                                WorldSharing.Extracted packs;
                                try {
                                    packs = WorldSharing.extract(offer.archive());
                                } catch (IOException error) {
                                    fail("Couldn't extract this world's resource packs. " + error.getMessage());
                                    return;
                                }
                                try {
                                    steam.loop().execute(() -> {
                                        if (cancelled) {
                                            stream.close();
                                            minecraft.execute(() -> worldFiles.release(packs));
                                            return;
                                        }
                                        try {
                                            MinecraftPeers.connect(steam.loop(), stream, minecraft, back, text -> status = text,
                                                    connected -> minecraft.execute(() -> ready(connected, packs)), reason -> {
                                                        minecraft.execute(() -> worldFiles.release(packs));
                                                        fail(reason);
                                                    });
                                        } catch (RuntimeException | LinkageError error) {
                                            minecraft.execute(() -> worldFiles.release(packs));
                                            EnderLinkClient.hookFailed("open the Minecraft login channel", error);
                                            fail("EnderLink couldn't start Minecraft login and entered safe mode.");
                                        }
                                    });
                                } catch (java.util.concurrent.RejectedExecutionException error) {
                                    minecraft.execute(() -> worldFiles.release(packs));
                                    fail("EnderLink shut down while preparing the world.");
                                }
                            });
                        }, this::fail);
                    }, this::fail, reason -> minecraft.execute(() -> {
                        if (!showPrompt()) return;
                        minecraft.setScreen(new WorldPasswordScreen(back, reason, entered ->
                                connect(minecraft, back, worldFiles, steam, peer, acceptPacks, entered)));
                    }));
                });
            } catch (IOException error) {
                fail("EnderLink couldn't read your installed mods. " + error.getMessage());
            } catch (RuntimeException | LinkageError error) {
                EnderLinkClient.hookFailed("check installed mods", error);
                fail("EnderLink couldn't check your installed mods and entered safe mode.");
            }
        });
    }

    private boolean showPrompt() {
        if (cancelled || client.currentScreen != this) return false;
        cancelled = true;
        return true;
    }

    private void ready(ClientConnection connected, WorldSharing.Extracted packs) {
        if (cancelled || client.currentScreen != this) {
            worldFiles.release(packs);
            connected.disconnect(Text.literal("Join cancelled."));
        } else {
            connection = connected;
            worldFiles.stage(connected, packs);
        }
    }

    private void review(Compatibility.Result result, String minecraft) {
        if (cancelled || client.currentScreen != this) return;
        cancelled = true;
        var screen = new ModSyncScreen(back, result, minecraft);
        client.setScreen(screen);
        screen.verifyInstalled();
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
        int size = Math.min(width - 16, 334);
        usePanel((width - size) / 2, Math.max(2, height / 2 - 35), size, 94);
        addDrawableChild(PartyUi.button("Cancel", width / 2 - 75, height / 2 + 30, 150, false, this::close));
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
        if (connection != null) {
            worldFiles.discard(connection);
            connection.disconnect(Text.literal("Join cancelled."));
        }
        client.setScreen(back);
    }

    @Override
    protected void renderContents(DrawContext context, int mouseX, int mouseY, float delta) {
        super.renderContents(context, mouseX, mouseY, delta);
        context.drawCenteredTextWithShadow(textRenderer, getTitle(), width / 2, height / 2 - 20, 0xffffff);
        context.drawCenteredTextWithShadow(textRenderer, status, width / 2, height / 2, 0xffffff);
    }
}
