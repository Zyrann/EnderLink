package dev.enderlink.client;

import dev.enderlink.steam.SteamService;
import dev.enderlink.transport.GuestConnection;
import dev.enderlink.transport.PeerTransport;
import io.netty.channel.EventLoop;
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
import java.util.function.Consumer;

final class JoiningScreen extends PartyScreen {
    interface Connector {
        Runnable dial(String password, Consumer<Link> connected, Consumer<String> failed,
                      Consumer<String> passwordNeeded);
    }

    record Link(EventLoop loop, PeerTransport.Stream<?> stream, SteamService steam, long steamId) {}
    record Route(String label, Connector connector) {
        static Route steam(SteamService steam, long peer) {
            return new Route("Steam", (password, connected, failed, passwordNeeded) ->
                    steam.join(peer, password, stream -> connected.accept(new Link(steam.loop(), stream, steam, peer)),
                            failed, passwordNeeded));
        }
    }
    private final Screen back;
    private volatile long deadline = System.nanoTime() + TimeUnit.SECONDS.toNanos(60);
    private final ClientWorldFiles worldFiles;
    private final GuestReconnect.Recovery recovery;
    private volatile Text status = Text.literal("Connecting through Steam…");
    private ClientConnection connection;
    private volatile boolean cancelled;
    private Runnable cancelJoin = () -> {};

    private JoiningScreen(Screen back, ClientWorldFiles worldFiles, GuestReconnect.Recovery recovery, int attempt) {
        super(Text.literal(recovery == null ? "Joining a friend's world"
                : "Reconnecting (" + attempt + "/" + ReconnectPolicy.MAX_ATTEMPTS + ")"));
        this.back = back;
        this.worldFiles = worldFiles;
        this.recovery = recovery;
    }

    static void connect(MinecraftClient client, Screen back, ClientWorldFiles worldFiles,
                        SteamService steam, long peer, Boolean acceptPacks, String password) {
        connect(client, back, worldFiles, Route.steam(steam, peer), acceptPacks, password);
    }

    static void connect(MinecraftClient client, Screen back, ClientWorldFiles worldFiles,
                        Route route, Boolean acceptPacks, String password) {
        var joining = new JoiningScreen(back, worldFiles, null, 0);
        client.setScreen(joining);
        joining.join(route, acceptPacks, password);
    }

    static JoiningScreen reconnect(MinecraftClient client, Screen back, ClientWorldFiles worldFiles,
                                   SteamService steam, long peer, GuestReconnect.Recovery recovery, int attempt) {
        var joining = new JoiningScreen(back, worldFiles, recovery, attempt);
        client.setScreen(joining);
        // A new connection asks again before accepting world packs or submitting a password.
        joining.join(Route.steam(steam, peer), null, "");
        return joining;
    }

    private void join(Route route, Boolean acceptPacks, String password) {
        var minecraft = client;
        status = Text.literal("Checking installed mods…");
        CompletableFuture.runAsync(() -> {
            try {
                var local = Compatibility.capture(false);
                minecraft.execute(() -> {
                    if (cancelled || minecraft.currentScreen != this) return;
                    status = Text.literal("Connecting through " + route.label() + "…");
                    cancelJoin = route.connector().dial(password, link -> {
                        var stream = link.stream();
                        if (cancelled) {
                            stream.close();
                            return;
                        }
                        deadline = System.nanoTime() + TimeUnit.MINUTES.toNanos(4);
                        status = Text.literal("Checking compatibility with the host…");
                        var hello = new JoinPreflight.Offer(local, Boolean.TRUE.equals(acceptPacks),
                                acceptPacks == null, WorldSharing.NO_PACKS);
                        JoinPreflight.run(link.loop(), stream, hello, false, offer -> {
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
                                            connect(minecraft, back, worldFiles, route, choice, password),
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
                                    link.loop().execute(() -> {
                                        if (cancelled) {
                                            stream.close();
                                            minecraft.execute(() -> worldFiles.release(packs));
                                            return;
                                        }
                                        try {
                                            MinecraftPeers.connect(link.loop(), stream, minecraft, back, text -> status = text,
                                                    connected -> minecraft.execute(() -> ready(connected, packs, link)), reason -> {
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
                                connect(minecraft, back, worldFiles, route, acceptPacks, entered)));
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
        GuestReconnect.cancel(recovery);
        return true;
    }

    private void ready(ClientConnection connected, WorldSharing.Extracted packs, Link route) {
        if (cancelled || client.currentScreen != this) {
            worldFiles.release(packs);
            connected.disconnect(Text.literal("Join cancelled."));
        } else {
            connection = connected;
            if (connected instanceof GuestConnection guest && route.steam() != null) {
                GuestReconnect.stage(guest, back, worldFiles, route.steam(), route.steamId());
            }
            worldFiles.stage(connected, packs);
        }
    }

    private void review(Compatibility.Result result, String minecraft) {
        if (cancelled || client.currentScreen != this) return;
        cancelled = true;
        GuestReconnect.cancel(recovery);
        var screen = new ModSyncScreen(back, result, minecraft);
        client.setScreen(screen);
        screen.verifyInstalled();
    }

    private void fail(String reason) {
        client.execute(() -> {
            if (cancelled || client.currentScreen != this) return;
            cancelAttempt();
            if (recovery != null) {
                GuestReconnect.failed(client, recovery, reason, ReconnectPolicy.temporaryFailure(reason));
            } else {
                client.setScreen(new DisconnectedScreen(back, Text.literal("Could not join"), Text.literal(reason)));
            }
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
        if (recovery != null && recovery.expired()) {
            fail("EnderLink stopped trying to reconnect after 45 seconds.");
            return;
        }
        if (connection != null) {
            if (connection.isOpen()) connection.tick();
            else connection.handleDisconnection();
        } else if (System.nanoTime() - deadline >= 0) {
            fail("The host didn't answer in time. Check that their world is still open.");
        }
    }

    @Override
    public void close() {
        GuestReconnect.cancel(recovery);
        cancelAttempt();
        client.setScreen(back);
    }

    void cancelAttempt() {
        cancelled = true;
        cancelJoin.run();
        if (connection != null) {
            if (connection instanceof GuestConnection guest) {
                guest.suppressReconnect();
                GuestReconnect.discard(guest);
            }
            worldFiles.discard(connection);
            connection.disconnect(Text.literal("Join cancelled."));
        }
    }

    boolean retryableDrop() { return connection instanceof GuestConnection guest && guest.droppedUnexpectedly(); }
    boolean loginOpen() { return connection != null && connection.isOpen(); }

    @Override
    protected void renderContents(DrawContext context, int mouseX, int mouseY, float delta) {
        super.renderContents(context, mouseX, mouseY, delta);
        context.drawCenteredTextWithShadow(textRenderer, getTitle(), width / 2, height / 2 - 20, 0xffffff);
        context.drawCenteredTextWithShadow(textRenderer, status, width / 2, height / 2, 0xffffff);
    }
}
