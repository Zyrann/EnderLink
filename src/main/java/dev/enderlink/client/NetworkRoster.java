package dev.enderlink.client;

import dev.enderlink.steam.SteamService;
import dev.enderlink.transport.GuestConnection;
import dev.enderlink.transport.PeerTransport;
import dev.enderlink.world.HostWorld;
import net.fabricmc.fabric.api.client.networking.v1.ClientPlayConnectionEvents;
import net.fabricmc.fabric.api.client.networking.v1.ClientPlayNetworking;
import net.fabricmc.fabric.api.event.lifecycle.v1.ServerTickEvents;
import net.fabricmc.fabric.api.networking.v1.PayloadTypeRegistry;
import net.fabricmc.fabric.api.networking.v1.ServerPlayNetworking;
import net.minecraft.client.network.ClientPlayNetworkHandler;
import net.minecraft.network.RegistryByteBuf;
import net.minecraft.network.codec.PacketCodec;
import net.minecraft.network.codec.PacketCodecs;
import net.minecraft.network.packet.CustomPayload;
import net.minecraft.server.integrated.IntegratedServer;
import net.minecraft.util.Identifier;

import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.UUID;
import java.util.regex.Pattern;

/** The host's observations of links to players already admitted to this world. */
final class NetworkRoster {
    private static final int MAX_PLAYERS = 16;
    private static final Pattern RELAY = Pattern.compile("[a-zA-Z0-9]{0,4}");
    private static View received;

    record PlayerLink(UUID player, PeerTransport.Metrics metrics) {}
    private record View(ClientPlayNetworkHandler connection, List<PlayerLink> players) {}

    private record Payload(String body) implements CustomPayload {
        private static final Id<Payload> ID = new Id<>(Identifier.of("enderlink", "network_roster"));
        private static final PacketCodec<RegistryByteBuf, Payload> CODEC = PacketCodec.tuple(
                PacketCodecs.string(2048), Payload::body, Payload::new);

        @Override public Id<Payload> getId() { return ID; }
    }

    private NetworkRoster() {}

    static void register(SteamService steam) {
        PayloadTypeRegistry.playS2C().register(Payload.ID, Payload.CODEC);
        ClientPlayNetworking.registerGlobalReceiver(Payload.ID, (payload, context) -> {
            var handler = context.player().networkHandler;
            context.client().execute(() -> {
                if (handler == context.client().getNetworkHandler() && handler.getConnection() instanceof GuestConnection) {
                    received = new View(handler, decode(payload.body()));
                }
            });
        });
        ClientPlayConnectionEvents.DISCONNECT.register((handler, client) -> {
            if (received != null && received.connection() == handler) received = null;
        });
        ServerTickEvents.END_SERVER_TICK.register(server -> {
            if (!(server instanceof IntegratedServer integrated) || server.getTicks() % 40 != 0
                    || !EnderLinkClient.sharing(integrated)) return;
            var world = HostWorld.get(server);
            if (world == null) return;
            var metrics = steam.connectionMetrics();
            var players = server.getPlayerManager().getPlayerList().stream().filter(world::knows).toList();
            var links = new ArrayList<PlayerLink>();
            for (var player : players) {
                var link = metrics.get(world.steamId(player.getUuid()));
                if (link != null && links.size() < MAX_PLAYERS) links.add(new PlayerLink(player.getUuid(), link));
            }
            var payload = new Payload(encode(links));
            for (var player : players) {
                if (world.steamId(player.getUuid()) != steam.localPeer() && ServerPlayNetworking.canSend(player, Payload.ID)) {
                    ServerPlayNetworking.send(player, payload);
                }
            }
        });
    }

    static List<PlayerLink> hostObserved(ClientPlayNetworkHandler connection) {
        return received != null && received.connection() == connection ? received.players() : List.of();
    }

    static String encode(List<PlayerLink> players) {
        var payload = new StringBuilder();
        for (var player : players) {
            var metric = player.metrics();
            payload.append(player.player()).append('\t').append(metric.pingMillis()).append('\t')
                    .append(metric.inboundLossPercent()).append('\t').append(metric.outboundLossPercent()).append('\t')
                    .append(metric.inboundBytesPerSecond()).append('\t').append(metric.outboundBytesPerSecond()).append('\t')
                    .append(metric.route().name()).append('\t').append(metric.relay()).append('\n');
        }
        return payload.toString();
    }

    static List<PlayerLink> decode(String payload) {
        var links = new ArrayList<PlayerLink>();
        var players = new HashSet<UUID>();
        for (String line : payload.split("\n", MAX_PLAYERS + 1)) {
            String[] fields = line.split("\t", -1);
            if (fields.length != 8 || fields[0].length() != 36 || !RELAY.matcher(fields[7]).matches()) continue;
            try {
                var player = UUID.fromString(fields[0]);
                int ping = Integer.parseInt(fields[1]);
                float inboundLoss = Float.parseFloat(fields[2]);
                float outboundLoss = Float.parseFloat(fields[3]);
                float inboundRate = Float.parseFloat(fields[4]);
                float outboundRate = Float.parseFloat(fields[5]);
                var route = PeerTransport.Route.valueOf(fields[6]);
                if (ping < -1 || !bounded(inboundLoss, 100) || !bounded(outboundLoss, 100)
                        || !bounded(inboundRate, Float.MAX_VALUE) || !bounded(outboundRate, Float.MAX_VALUE)
                        || !players.add(player)) continue;
                links.add(new PlayerLink(player, new PeerTransport.Metrics(ping, inboundLoss, outboundLoss,
                        inboundRate, outboundRate, route, fields[7])));
                if (links.size() == MAX_PLAYERS) break;
            } catch (IllegalArgumentException malformed) {
                // This row cannot affect the connection or the rest of the dashboard.
            }
        }
        return List.copyOf(links);
    }

    private static boolean bounded(float value, float max) {
        return Float.isFinite(value) && (value == -1 || value >= 0 && value <= max);
    }
}
