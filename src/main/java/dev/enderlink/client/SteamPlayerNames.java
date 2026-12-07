package dev.enderlink.client;

import dev.enderlink.SafeMode;
import dev.enderlink.transport.GuestConnection;
import dev.enderlink.world.HostWorld;
import dev.enderlink.world.WorldCommands;
import net.minecraft.client.MinecraftClient;
import net.minecraft.client.network.ClientPlayNetworkHandler;
import net.minecraft.entity.player.PlayerEntity;
import net.minecraft.server.integrated.IntegratedServer;
import net.minecraft.server.network.ServerPlayerEntity;
import net.minecraft.text.Text;

import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;

public final class SteamPlayerNames {
    static final String NOTICE = "steam_names";
    private static final int MAX_PLAYERS = 64;
    private static final int MAX_NAME_POINTS = 32;
    private static ClientPlayNetworkHandler lastConnection;
    private static Map<UUID, Text> displayedNames = Map.of();

    private List<ServerPlayerEntity> lastRecipients = List.of();
    private String lastSnapshot = "";

    void publish(IntegratedServer server) {
        if (server.getTicks() % 20 != 0) return;
        var world = HostWorld.get(server);
        if (world == null || !EnderLinkClient.sharing(server)) {
            reset();
            return;
        }
        var players = server.getPlayerManager().getPlayerList().stream().filter(world::knows)
                .limit(MAX_PLAYERS).toList();
        StringBuilder snapshot = new StringBuilder();
        for (var player : players) {
            snapshot.append(player.getUuid()).append('\t').append(serverName(player)).append('\n');
        }
        String payload = snapshot.toString();
        if (!payload.equals(lastSnapshot) || !players.equals(lastRecipients)) {
            lastSnapshot = payload;
            lastRecipients = players;
            for (var player : players) WorldCommands.send(player, NOTICE, payload);
        }
    }

    void reset() {
        lastSnapshot = "";
        lastRecipients = List.of();
    }

    static void receive(MinecraftClient client, ClientPlayNetworkHandler handler, String payload) {
        if (!usingEnderLink(client) || handler != client.getNetworkHandler()) return;
        var names = new HashMap<UUID, Text>();
        for (String line : payload.split("\n", MAX_PLAYERS + 1)) {
            int separator = line.indexOf('\t');
            if (separator != 36 || names.size() >= MAX_PLAYERS) continue;
            try {
                var id = UUID.fromString(line.substring(0, separator));
                names.put(id, Text.literal(clean(line.substring(separator + 1))));
            } catch (IllegalArgumentException ignored) {
                // Ignore malformed display data without changing player identities.
            }
        }
        lastConnection = handler;
        displayedNames = Map.copyOf(names);
    }

    static void disconnect() {
        lastConnection = null;
        displayedNames = Map.of();
    }

    public static Text display(PlayerEntity player, Text original) {
        if (player instanceof ServerPlayerEntity serverPlayer) {
            if (!(serverPlayer.getServer() instanceof IntegratedServer server) || !EnderLinkClient.sharing(server)) return original;
            var world = HostWorld.get(server);
            return world != null && world.knows(serverPlayer) ? Text.literal(serverName(serverPlayer)) : original;
        }
        return clientLabel(player.getUuid(), original);
    }

    public static Text clientLabel(UUID id, Text original) {
        MinecraftClient client = MinecraftClient.getInstance();
        if (!usingEnderLink(client)) return original;
        return client.getNetworkHandler() == lastConnection ? displayedNames.getOrDefault(id, Text.empty()) : Text.empty();
    }

    public static Text scoreboardLabel(String owner, Text original) {
        MinecraftClient client = MinecraftClient.getInstance();
        if (!usingEnderLink(client)) return original;
        var player = client.getNetworkHandler().getPlayerListEntry(owner);
        return player == null ? original : clientLabel(player.getProfile().getId(), original);
    }

    private static boolean usingEnderLink(MinecraftClient client) {
        if (SafeMode.failure() != null || client == null || client.getNetworkHandler() == null) return false;
        return client.getNetworkHandler().getConnection() instanceof GuestConnection
                || EnderLinkClient.sharing(client.getServer());
    }

    private static String serverName(ServerPlayerEntity player) {
        var world = HostWorld.get(player.getServer());
        return world == null ? "" : clean(EnderLinkClient.steamDisplayName(world.steamId(player.getUuid())));
    }

    static String clean(String name) {
        if (name == null) return "";
        var result = new StringBuilder();
        name.codePoints()
                .filter(point -> !Character.isISOControl(point) && point != '§'
                        && Character.getType(point) != Character.LINE_SEPARATOR
                        && Character.getType(point) != Character.PARAGRAPH_SEPARATOR
                        && !isBidiOverride(point))
                .limit(MAX_NAME_POINTS).forEach(result::appendCodePoint);
        return result.toString().strip();
    }

    private static boolean isBidiOverride(int point) {
        return (point >= 0x202a && point <= 0x202e) || (point >= 0x2066 && point <= 0x2069);
    }
}
