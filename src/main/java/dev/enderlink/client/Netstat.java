package dev.enderlink.client;

import dev.enderlink.steam.SteamService;
import dev.enderlink.transport.PeerTransport;
import net.fabricmc.fabric.api.client.message.v1.ClientSendMessageEvents;
import net.minecraft.client.MinecraftClient;
import net.minecraft.text.Text;

import java.util.Locale;
import java.util.Map;
import java.util.function.Supplier;

final class Netstat {
    private Netstat() {}

    static void register(SteamService steam, Supplier<Map<String, PeerTransport.Metrics>> epicLinks) {
        // An exact interceptor lets Fabric forward the remaining /enderlink commands to the server.
        ClientSendMessageEvents.ALLOW_COMMAND.register(command -> {
            if (!matches(command)) return true;
            MinecraftClient client = MinecraftClient.getInstance();
            client.execute(() -> show(client, steam, epicLinks.get()));
            return false;
        });
    }

    static boolean matches(String command) {
        return "enderlink netstat".equals(command.strip());
    }

    private static void show(MinecraftClient client, SteamService steam, Map<String, PeerTransport.Metrics> epicLinks) {
        var chat = client.inGameHud.getChatHud();
        var steamLinks = steam.connectionMetrics();
        if (steamLinks.isEmpty() && epicLinks.isEmpty()) {
            chat.addMessage(Text.literal("EnderLink has no active peer measurements yet."));
            return;
        }
        for (var entry : steamLinks.entrySet().stream().sorted(Map.Entry.comparingByKey(Long::compareUnsigned)).toList()) {
            long peer = entry.getKey();
            String name = steam.friends().stream().filter(friend -> friend.id() == peer)
                    .map(SteamService.Friend::name).findFirst().orElse("peer");
            chat.addMessage(Text.literal(describe("Steam " + name, entry.getValue())));
        }
        for (var entry : epicLinks.entrySet().stream().sorted(Map.Entry.comparingByKey()).toList()) {
            chat.addMessage(Text.literal(describe("Epic " + entry.getKey(), entry.getValue())));
        }
    }

    static String describe(String name, PeerTransport.Metrics metrics) {
        String route = switch (metrics.route()) {
            case DIRECT -> "Direct";
            case RELAY -> metrics.relay().isBlank() ? "Relay" : "Relay " + metrics.relay();
            case UNKNOWN -> "Route unavailable";
        };
        return name + " | Ping " + (metrics.pingMillis() < 0 ? "—" : metrics.pingMillis() + " ms") + " | " + route
                + " | Estimated loss in " + quantity(metrics.inboundLossPercent(), "%")
                + ", out " + quantity(metrics.outboundLossPercent(), "%")
                + " | Rate in " + quantity(metrics.inboundBytesPerSecond() / 1024f, " KiB/s")
                + ", out " + quantity(metrics.outboundBytesPerSecond() / 1024f, " KiB/s")
                + " | Pending reliable " + quantity(metrics.pendingReliableBytes() / 1024f, " KiB");
    }

    private static String quantity(float value, String units) {
        return value < 0 || !Float.isFinite(value) ? "—" : String.format(Locale.ROOT, "%.1f", value) + units;
    }
}
