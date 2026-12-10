package dev.enderlink.client;

import dev.enderlink.SafeMode;
import dev.enderlink.steam.SteamService;
import dev.enderlink.transport.GuestConnection;
import net.fabricmc.fabric.api.client.event.lifecycle.v1.ClientLifecycleEvents;
import net.fabricmc.fabric.api.client.event.lifecycle.v1.ClientTickEvents;
import net.fabricmc.fabric.api.client.networking.v1.ClientPlayConnectionEvents;
import net.minecraft.client.MinecraftClient;
import net.minecraft.client.gui.DrawContext;
import net.minecraft.client.gui.screen.DisconnectedScreen;
import net.minecraft.client.gui.screen.Screen;
import net.minecraft.text.Text;

/** Remembers a guest's destination for the life of their in-game session and bounded retry window. */
final class GuestReconnect {
    private record Destination(Screen back, ClientWorldFiles files, SteamService steam, long peer) {}
    private record Session(GuestConnection connection, Destination destination) {}

    static final class Recovery {
        private final Destination destination;
        private final ReconnectPolicy policy;
        private Screen waitingScreen;
        private JoiningScreen attempt;
        private boolean restartingSteam;
        private String reason = "The Steam connection was interrupted.";

        private Recovery(Destination destination) {
            this.destination = destination;
            policy = new ReconnectPolicy(System.nanoTime());
        }

        boolean expired() { return policy.expired(System.nanoTime()); }
    }

    private static Session staged;
    private static Session active;
    private static Recovery recovery;

    private GuestReconnect() {}

    static void register() {
        ClientPlayConnectionEvents.JOIN.register((handler, sender, client) -> client.execute(() -> {
            active = staged != null && handler.getConnection() == staged.connection() ? staged : null;
            staged = null;
            recovery = null;
        }));
        ClientPlayConnectionEvents.DISCONNECT.register((handler, client) -> client.execute(() -> {
            if (active == null || handler.getConnection() != active.connection()) return;
            var old = active;
            active = null;
            if (old.connection().droppedUnexpectedly() && SafeMode.failure() == null) {
                recovery = new Recovery(old.destination());
            }
        }));
        ClientTickEvents.END_CLIENT_TICK.register(GuestReconnect::tick);
        ClientLifecycleEvents.CLIENT_STOPPING.register(client -> {
            staged = null;
            active = null;
            recovery = null;
        });
    }

    static void stage(GuestConnection connection, Screen back, ClientWorldFiles files, SteamService steam, long peer) {
        staged = new Session(connection, new Destination(back, files, steam, peer));
    }

    static void discard(GuestConnection connection) {
        if (staged != null && staged.connection() == connection) staged = null;
    }

    static boolean hostLeaving(MinecraftClient client, long peer) {
        if (active != null && active.destination().peer() == peer) {
            active.connection().suppressReconnect();
            return true;
        }
        var current = recovery;
        if (current == null || current.destination.peer() != peer) return false;
        recovery = null;
        if (client.world == null && (client.currentScreen == current.waitingScreen
                || client.currentScreen == current.attempt || client.currentScreen instanceof DisconnectedScreen)) {
            if (current.attempt != null) current.attempt.cancelAttempt();
            client.setScreen(new DisconnectedScreen(current.destination.back(), Text.literal("World closed"),
                    Text.literal("The host is closing the world.")));
        }
        return true;
    }

    static long currentHost() {
        return active != null ? active.destination().peer() : recovery != null ? recovery.destination.peer() : 0;
    }

    static void cancel(Recovery current) {
        if (recovery == current) recovery = null;
    }

    static void failed(MinecraftClient client, Recovery current, String reason, boolean retryable) {
        if (recovery != current) return;
        current.attempt = null;
        current.reason = reason;
        long now = System.nanoTime();
        if (retryable && current.policy.canRetry(now) && SafeMode.failure() == null) {
            current.policy.retryAfter(now);
            waitForRetry(client, current);
        } else finish(client, current, reason);
    }

    private static void tick(MinecraftClient client) {
        if (staged != null && !staged.connection().isOpen()) staged = null;
        var current = recovery;
        if (current == null) return;
        if (current.attempt != null) {
            if (client.currentScreen == current.attempt || current.attempt.loginOpen()) return;
            if (client.world != null) return;
            if (client.currentScreen instanceof DisconnectedScreen && current.attempt.retryableDrop()) {
                failed(client, current, "The connection dropped during login.", true);
            } else recovery = null;
            return;
        }
        if (current.waitingScreen == null) {
            if (client.world != null) return;
            if (!(client.currentScreen instanceof DisconnectedScreen)) {
                recovery = null;
                return;
            }
            waitForRetry(client, current);
        } else if (client.currentScreen != current.waitingScreen) {
            recovery = null;
            return;
        }
        long now = System.nanoTime();
        if (!current.policy.canRetry(now) || SafeMode.failure() != null) {
            finish(client, current, current.reason + " EnderLink stopped trying to reconnect.");
            return;
        }
        var destination = current.destination;
        if (!destination.steam().status().ready()) {
            if (!current.restartingSteam && !destination.steam().status().checking()
                    && !destination.steam().loop().isShuttingDown()) {
                current.restartingSteam = true;
                destination.steam().start();
            }
            return;
        }
        if (current.policy.ready(now)) {
            int attemptNumber = current.policy.beginAttempt();
            current.attempt = JoiningScreen.reconnect(client, destination.back(), destination.files(),
                    destination.steam(), destination.peer(), current, attemptNumber);
        }
    }

    private static void waitForRetry(MinecraftClient client, Recovery current) {
        current.waitingScreen = new WaitingScreen(current);
        client.setScreen(current.waitingScreen);
    }

    private static void finish(MinecraftClient client, Recovery current, String reason) {
        recovery = null;
        client.setScreen(new DisconnectedScreen(current.destination.back(), Text.literal("Could not reconnect"), Text.literal(reason)));
    }

    private static final class WaitingScreen extends PartyScreen {
        private final Recovery current;

        WaitingScreen(Recovery current) {
            super(Text.literal("Reconnecting to your friend's world"));
            this.current = current;
        }

        @Override protected void init() {
            int panelWidth = Math.min(width - 16, 300);
            usePanel((width - panelWidth) / 2, height / 2 - 42, panelWidth, 84);
            addDrawableChild(PartyUi.button("Cancel", width / 2 - 48, height / 2 + 13, 96, false, this::close));
        }

        @Override protected void renderContents(DrawContext context, int mouseX, int mouseY, float delta) {
            super.renderContents(context, mouseX, mouseY, delta);
            context.drawCenteredTextWithShadow(textRenderer, getTitle(), width / 2, height / 2 - 25, PartyUi.ACCENT);
            String detail = current.destination.steam().status().ready()
                    ? "Waiting to retry…" : "Waiting for Steam to reconnect…";
            context.drawCenteredTextWithShadow(textRenderer, detail, width / 2, height / 2 - 7, PartyUi.MUTED);
        }

        @Override public void close() {
            cancel(current);
            client.setScreen(current.destination.back());
        }
    }
}
