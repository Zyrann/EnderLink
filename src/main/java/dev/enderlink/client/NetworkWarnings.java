package dev.enderlink.client;

import dev.enderlink.steam.SteamService;
import dev.enderlink.transport.GuestConnection;
import net.minecraft.client.MinecraftClient;
import net.minecraft.client.toast.SystemToast;
import net.minecraft.text.Text;

import java.util.Map;
import java.util.concurrent.TimeUnit;

final class NetworkWarnings {
    private static final ConnectionHealth HEALTH = new ConnectionHealth();
    private static final SystemToast.Type WARNING = new SystemToast.Type();
    private static long lastCheck;

    private NetworkWarnings() {}

    static void tick(MinecraftClient client, SteamService steam) {
        var handler = client.getNetworkHandler();
        boolean joined = handler != null && handler.getConnection() instanceof GuestConnection;
        if (client.world == null || !(steam.hosting() || joined)) {
            HEALTH.sample(Map.of());
            lastCheck = 0;
            return;
        }
        long now = System.nanoTime();
        if (lastCheck != 0 && now - lastCheck < TimeUnit.SECONDS.toNanos(1)) return;
        lastCheck = now;

        var metrics = steam.connectionMetrics();
        for (long peer : HEALTH.sample(metrics)) {
            String name = steam.friends().stream().filter(friend -> friend.id() == peer)
                    .map(SteamService.Friend::name).findFirst().orElse(joined ? "The host" : "A friend");
            var sample = metrics.get(peer);
            String condition = sample.pingMillis() >= 250 ? "high ping (" + sample.pingMillis() + " ms)"
                    : "high estimated packet loss";
            client.getToastManager().add(SystemToast.create(client, WARNING, Text.literal("EnderLink connection warning"),
                    Text.literal(name + " has " + condition + ".")));
        }
    }
}
