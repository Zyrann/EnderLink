package dev.enderlink.client;

import dev.enderlink.steam.SteamService;
import net.fabricmc.loader.api.FabricLoader;
import dev.enderlink.SafeMode;
import net.fabricmc.api.ClientModInitializer;
import net.fabricmc.fabric.api.client.event.lifecycle.v1.ClientLifecycleEvents;
import net.fabricmc.fabric.api.client.event.lifecycle.v1.ClientTickEvents;
import net.fabricmc.fabric.api.client.screen.v1.ScreenEvents;
import net.fabricmc.fabric.api.client.screen.v1.Screens;
import net.fabricmc.fabric.api.event.lifecycle.v1.ServerLifecycleEvents;
import net.minecraft.client.MinecraftClient;
import net.minecraft.client.gui.screen.ConfirmScreen;
import net.minecraft.client.gui.screen.GameMenuScreen;
import net.minecraft.client.gui.screen.Screen;
import net.minecraft.client.gui.screen.TitleScreen;
import net.minecraft.client.gui.widget.ButtonWidget;
import net.minecraft.client.gui.widget.ClickableWidget;
import net.minecraft.client.toast.SystemToast;
import net.minecraft.server.integrated.IntegratedServer;
import net.minecraft.server.network.ServerLoginNetworkHandler;
import net.minecraft.text.Text;
import net.minecraft.util.WorldSavePath;
import org.slf4j.LoggerFactory;

import java.io.IOException;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.atomic.AtomicLong;
import java.util.function.Consumer;

public final class EnderLinkClient implements ClientModInitializer {
    private static final SystemToast.Type STEAM_TOAST = new SystemToast.Type();
    private static final SystemToast.Type INVITE_TOAST = new SystemToast.Type();
    private static final SystemToast.Type SAFETY_TOAST = new SystemToast.Type();
    private static final long INVITE_LIFETIME = TimeUnit.MINUTES.toNanos(5);
    private static volatile EnderLinkClient instance;

    private record ReceivedInvite(SteamService.Invite invite, long expiresAt) {}

    private final Map<Long, ReceivedInvite> invites = new LinkedHashMap<>();
    private final ClientWorldFiles worldFiles = new ClientWorldFiles();
    private final AtomicLong hostingGeneration = new AtomicLong();
    private SteamService steam;
    private volatile IntegratedServer hostServer;
    private boolean startupNoticeShown;
    private boolean safeModeShown;

    @Override
    public void onInitializeClient() {
        instance = this;
        steam = new SteamService(invite -> MinecraftClient.getInstance().execute(() -> receiveInvite(invite)));
        worldFiles.register();
        ClientLifecycleEvents.CLIENT_STARTED.register(client -> {
            try {
                // Load the optional login mixin before allowing any Steam player connection.
                ServerLoginNetworkHandler.class.getDeclaredMethods();
                if (!SafeMode.loginHookReady()) {
                    SafeMode.disable("EnderLink's Minecraft login hook didn't load. Check latest.log for mod conflicts.");
                }
                if (!SafeMode.pauseHookReady()) {
                    SafeMode.disable("EnderLink's pause-menu hook didn't load. Check latest.log for mod conflicts.");
                }
                if (SafeMode.failure() == null) steam.start();
            } catch (RuntimeException | LinkageError error) {
                hookFailed("load the Minecraft login hook", error);
            }
        });
        ClientLifecycleEvents.CLIENT_STOPPING.register(client -> {
            worldFiles.clear();
            steam.close();
        });
        ServerLifecycleEvents.SERVER_STOPPING.register(server -> {
            if (server == hostServer) stopHosting();
        });
        ClientTickEvents.END_CLIENT_TICK.register(this::tick);
        ScreenEvents.AFTER_INIT.register(this::addMenuButtons);
    }

    SteamService steam() { return steam; }

    private void tick(MinecraftClient client) {
        worldFiles.tick();
        String reason = SafeMode.failure();
        if (reason != null) {
            if (!safeModeShown) {
                safeModeShown = true;
                stopHosting();
                invites.clear();
                worldFiles.clear();
                steam.close();
                toast(SAFETY_TOAST, "EnderLink safe mode", reason);
            }
            return;
        }
        if (hostServer != null && hostServer != client.getServer()) stopHosting();
        long now = System.nanoTime();
        invites.values().removeIf(invite -> now - invite.expiresAt() >= 0);
        if (startupNoticeShown || !(client.currentScreen instanceof TitleScreen) || steam.status().checking()) return;
        startupNoticeShown = true;
        if (steam.status().ready()) {
            steamReady();
        } else {
            client.setScreen(new SteamSetupScreen(client.currentScreen, steam));
        }
    }

    private void addMenuButtons(MinecraftClient client, Screen screen, int width, int height) {
        boolean title = screen instanceof TitleScreen;
        if (!title && !(screen instanceof GameMenuScreen menu && menu.shouldShowMenu())) return;
        var buttons = Screens.getButtons(screen);
        addMenuButton(buttons, "EnderLink Friends", width, height, title ? 6 : height - 48,
                () -> openFriends(client, screen, false));
        if (title || client.getServer() != null) {
            addMenuButton(buttons, "Open to friends", width, height, title ? 28 : height - 26,
                    () -> openFriends(client, screen, true));
        }
    }

    private static void addMenuButton(List<ClickableWidget> buttons,
                                      String label, int width, int height, int preferredY, Runnable action) {
        int buttonWidth = Math.min(120, width - 12);
        int[] columns = {width - buttonWidth - 6, 6, (width - buttonWidth) / 2};
        for (int distance = 0; distance < height; distance++) {
            for (int y : new int[] {preferredY - distance, preferredY + distance}) {
                if (y < 6 || y + 20 > height - 6) continue;
                for (int x : columns) {
                    boolean overlaps = buttons.stream().anyMatch(widget -> widget.visible
                            && x - 2 < widget.getX() + widget.getWidth() && x + buttonWidth + 2 > widget.getX()
                            && y - 2 < widget.getY() + widget.getHeight() && y + 22 > widget.getY());
                    if (overlaps) continue;
                    buttons.add(ButtonWidget.builder(Text.literal(label), button -> action.run())
                            .dimensions(x, y, buttonWidth, 20).build());
                    return;
                }
            }
        }
    }

    private void openFriends(MinecraftClient client, Screen back, boolean hostIntent) {
        String reason = SafeMode.failure();
        if (reason != null) {
            client.setScreen(new net.minecraft.client.gui.screen.DisconnectedScreen(back,
                    Text.literal("EnderLink safe mode"), Text.literal(reason)));
            return;
        }
        var friends = new FriendsScreen(back, this);
        if (hostIntent && client.getServer() == null) {
            friends.showMessage("Choose a singleplayer world, then open it to friends from the pause menu.");
        }
        if (steam.status().ready()) {
            client.setScreen(friends);
            if (hostIntent && client.getServer() != null && !sharing(client.getServer())) host(friends, friends::showMessage);
        } else {
            client.setScreen(new SteamSetupScreen(friends, steam));
        }
    }

    void host(Screen back, Consumer<String> result) {
        var client = MinecraftClient.getInstance();
        IntegratedServer server = client.getServer();
        if (server == null || client.world == null) {
            result.accept("Open a singleplayer world first.");
            return;
        }
        var world = server.getSavePath(WorldSavePath.ROOT);
        try {
            var available = WorldSharing.availablePacks(client.getResourcePackDir(), world);
            var requirements = ClientModRequirements.capture();
            var namespaces = ClientModRequirements.syncedNamespaces();
            var selectedMods = requirements.suggest(namespaces);
            var clientRegistryMods = ClientModRequirements.clientRegistryMods(FabricLoader.getInstance().getAllMods(), namespaces);
            client.setScreen(new SharingScreen(back, available, requirements, selectedMods, clientRegistryMods, (selected, requiredMods) -> {
                client.setScreen(back);
                result.accept("Preparing this world's EnderLink sharing…");
                hostServer = server;
                long generation = hostingGeneration.incrementAndGet();
                CompletableFuture.runAsync(() -> {
                    try {
                        var manifest = Compatibility.capture(true, requiredMods, clientRegistryMods);
                        var archive = WorldSharing.createArchive(selected);
                        client.execute(() -> {
                            if (hostingGeneration.get() != generation || client.getServer() != server
                                    || SafeMode.failure() != null) return;
                            var offer = new JoinPreflight.Offer(manifest, false, archive);
                            steam.host(stream -> JoinPreflight.run(steam.loop(), stream, offer, true, ignored -> {
                                if (hostServer != server || SafeMode.failure() != null) {
                                    stream.close();
                                    return;
                                }
                                try {
                                    MinecraftPeers.accept(steam.loop(), stream, server);
                                } catch (RuntimeException | LinkageError error) {
                                    stream.close();
                                    hookFailed("open the Minecraft login channel", error);
                                }
                            }, reason -> LoggerFactory.getLogger("EnderLink").info("Steam join stopped during compatibility: {}", reason)), result);
                        });
                    } catch (IOException error) {
                        client.execute(() -> {
                            if (hostingGeneration.get() == generation) result.accept(error.getMessage());
                        });
                    } catch (RuntimeException | LinkageError error) {
                        hookFailed("prepare the world for sharing", error);
                    }
                });
            }));
        } catch (IOException error) {
            result.accept(error.getMessage());
        } catch (RuntimeException | LinkageError error) {
            hookFailed("check this world's client mod requirements", error);
            result.accept("EnderLink couldn't check this world's client mod requirements and entered safe mode.");
        }
    }

    void stopHosting() {
        hostingGeneration.incrementAndGet();
        hostServer = null;
        if (!steam.loop().isShuttingDown()) steam.stopHosting();
    }

    public static boolean sharing(IntegratedServer server) {
        var link = instance;
        return SafeMode.failure() == null && link != null && link.hostServer == server && link.steam.code() != null;
    }

    void join(Screen back, long peer, long token) {
        MinecraftClient client = MinecraftClient.getInstance();
        if (client.world != null) {
            client.setScreen(new ConfirmScreen(confirmed -> {
                if (!confirmed) {
                    client.setScreen(back);
                    return;
                }
                stopHosting();
                var title = new TitleScreen();
                client.disconnect(title);
                join(new FriendsScreen(title, this), peer, token);
            }, Text.literal("Leave your current world?"), Text.literal("EnderLink will connect you to your friend's world.")));
            return;
        }
        client.setScreen(new JoinOptionsScreen(back, acceptPacks -> {
            if (SafeMode.failure() != null) {
                openFriends(client, back, false);
                return;
            }
            var joining = new JoiningScreen(back, worldFiles);
            client.setScreen(joining);
            joining.join(steam, peer, token, acceptPacks);
        }));
    }

    List<SteamService.Invite> invites() {
        return invites.values().stream().map(ReceivedInvite::invite).toList();
    }

    void dismissInvite(long id) { invites.remove(id); }

    private void steamReady() { toast(STEAM_TOAST, "EnderLink", steam.status().message()); }

    private void receiveInvite(SteamService.Invite invite) {
        if (SafeMode.failure() != null) return;
        if (invites.containsKey(invite.from())) return;
        if (invites.size() >= 16) invites.remove(invites.keySet().iterator().next());
        invites.put(invite.from(), new ReceivedInvite(invite, System.nanoTime() + INVITE_LIFETIME));
        toast(INVITE_TOAST, "EnderLink invite", invite.name() + " invited you. Open EnderLink Friends to join.");
    }

    static void worldFileNotice(String message) { toast(SAFETY_TOAST, "EnderLink world sharing", message); }

    static void hookFailed(String action, Throwable error) {
        LoggerFactory.getLogger("EnderLink").error("Failed to {}", action, error);
        SafeMode.disable("EnderLink couldn't " + action + ". See latest.log for details.");
    }

    private static void toast(SystemToast.Type type, String title, String message) {
        var client = MinecraftClient.getInstance();
        client.getToastManager().add(SystemToast.create(client, type, Text.literal(title), Text.literal(message)));
    }
}
