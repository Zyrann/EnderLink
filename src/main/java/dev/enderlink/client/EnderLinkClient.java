package dev.enderlink.client;

import dev.enderlink.steam.SteamService;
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
import net.minecraft.text.Text;

import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.concurrent.TimeUnit;
import java.util.function.Consumer;

public final class EnderLinkClient implements ClientModInitializer {
    private static final SystemToast.Type STEAM_TOAST = new SystemToast.Type();
    private static final SystemToast.Type INVITE_TOAST = new SystemToast.Type();
    private static final long INVITE_LIFETIME = TimeUnit.MINUTES.toNanos(5);
    private static volatile EnderLinkClient instance;

    private record ReceivedInvite(SteamService.Invite invite, long expiresAt) {}

    private final Map<Long, ReceivedInvite> invites = new LinkedHashMap<>();
    private SteamService steam;
    private volatile IntegratedServer hostServer;
    private boolean startupNoticeShown;

    @Override
    public void onInitializeClient() {
        instance = this;
        steam = new SteamService(invite -> MinecraftClient.getInstance().execute(() -> receiveInvite(invite)));
        ClientLifecycleEvents.CLIENT_STARTED.register(client -> steam.start());
        ClientLifecycleEvents.CLIENT_STOPPING.register(client -> steam.close());
        ServerLifecycleEvents.SERVER_STOPPING.register(server -> {
            if (server == hostServer) stopHosting();
        });
        ClientTickEvents.END_CLIENT_TICK.register(this::tick);
        ScreenEvents.AFTER_INIT.register(this::addMenuButtons);
    }

    SteamService steam() { return steam; }

    private void tick(MinecraftClient client) {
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
        var friends = new FriendsScreen(back, this);
        if (hostIntent && client.getServer() == null) {
            friends.showMessage("Choose a singleplayer world, then open it to friends from the pause menu.");
        }
        if (steam.status().ready()) {
            client.setScreen(friends);
            if (hostIntent && client.getServer() != null && !sharing(client.getServer())) host(friends::showMessage);
        } else {
            client.setScreen(new SteamSetupScreen(friends, steam));
        }
    }

    void host(Consumer<String> result) {
        var client = MinecraftClient.getInstance();
        IntegratedServer server = client.getServer();
        if (server == null || client.world == null) {
            result.accept("Open a singleplayer world first.");
            return;
        }
        hostServer = server;
        steam.host(stream -> MinecraftPeers.accept(steam.loop(), stream, server), result);
    }

    void stopHosting() {
        hostServer = null;
        steam.stopHosting();
    }

    public static boolean sharing(IntegratedServer server) {
        var link = instance;
        return link != null && link.hostServer == server && link.steam.code() != null;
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
        var joining = new JoiningScreen(back);
        client.setScreen(joining);
        joining.join(steam, peer, token);
    }

    List<SteamService.Invite> invites() {
        return invites.values().stream().map(ReceivedInvite::invite).toList();
    }

    void dismissInvite(long id) { invites.remove(id); }

    private void steamReady() { toast(STEAM_TOAST, "EnderLink", steam.status().message()); }

    private void receiveInvite(SteamService.Invite invite) {
        if (invites.containsKey(invite.from())) return;
        if (invites.size() >= 16) invites.remove(invites.keySet().iterator().next());
        invites.put(invite.from(), new ReceivedInvite(invite, System.nanoTime() + INVITE_LIFETIME));
        toast(INVITE_TOAST, "EnderLink invite", invite.name() + " invited you. Open EnderLink Friends to join.");
    }

    private static void toast(SystemToast.Type type, String title, String message) {
        var client = MinecraftClient.getInstance();
        client.getToastManager().add(SystemToast.create(client, type, Text.literal(title), Text.literal(message)));
    }
}
