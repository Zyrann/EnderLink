package dev.enderlink.client;

import dev.enderlink.transport.PeerChannel;
import dev.enderlink.transport.GuestConnection;
import dev.enderlink.transport.PeerConnection;
import dev.enderlink.transport.PeerIdentity;
import dev.enderlink.transport.PeerTransport;
import io.netty.channel.EventLoop;
import io.netty.handler.timeout.ReadTimeoutHandler;
import net.minecraft.client.MinecraftClient;
import net.minecraft.client.gui.screen.Screen;
import net.minecraft.client.network.ClientLoginNetworkHandler;
import net.minecraft.client.network.ServerInfo;
import net.minecraft.network.ClientConnection;
import net.minecraft.network.NetworkSide;
import net.minecraft.network.packet.c2s.login.LoginHelloC2SPacket;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.network.ServerHandshakeNetworkHandler;
import net.minecraft.text.Text;
import net.minecraft.util.Uuids;

import java.time.Duration;
import java.util.function.Consumer;

final class MinecraftPeers {
    private static final String HANDSHAKE_HOST = "enderlink.invalid";

    private MinecraftPeers() {}

    static void accept(EventLoop loop, PeerTransport.Stream<Long> stream, MinecraftServer server, boolean allowOffline) {
        accept(loop, stream, PeerIdentity.steam(stream.remotePeer()), server, allowOffline);
    }

    static void accept(EventLoop loop, PeerTransport.Stream<?> stream, PeerIdentity peer,
                       MinecraftServer server, boolean allowOffline) {
        if (!server.isRunning()) {
            stream.close();
            return;
        }
        var connection = new PeerConnection(NetworkSide.SERVERBOUND, peer, allowOffline);
        var channel = pipeline(stream, connection);
        channel.config().setAutoRead(false);
        connection.setInitialPacketListener(new ServerHandshakeNetworkHandler(server, connection));
        loop.register(channel).addListener(future -> {
            if (!future.isSuccess()) {
                stream.close();
                return;
            }
            // ServerNetworkIo holds its connection-list monitor while ticking existing channels.
            server.execute(() -> {
                if (server.isRunning() && channel.isOpen()) {
                    server.getNetworkIo().getConnections().add(connection);
                    channel.config().setAutoRead(true);
                } else {
                    channel.close();
                }
            });
        });
    }

    static void connect(EventLoop loop, PeerTransport.Stream<?> stream, MinecraftClient client,
                        Screen back, Consumer<Text> status, Consumer<ClientConnection> connected,
                        Consumer<String> failed) {
        var connection = new GuestConnection();
        var channel = pipeline(stream, connection);
        var serverInfo = new ServerInfo("EnderLink", HANDSHAKE_HOST, ServerInfo.ServerType.OTHER);
        var login = new ClientLoginNetworkHandler(connection, client, serverInfo, back, false,
                Duration.ZERO, status, null);
        loop.register(channel).addListener(future -> {
            if (!future.isSuccess()) {
                stream.close();
                failed.accept("Minecraft couldn't start login over the peer connection.");
                return;
            }
            try {
                connection.connect(HANDSHAKE_HOST, 25565, login);
                var session = client.getSession();
                var uuid = session.getUuidOrNull();
                if (uuid == null) uuid = Uuids.getOfflinePlayerUuid(session.getUsername());
                connection.send(new LoginHelloC2SPacket(session.getUsername(), uuid));
                connected.accept(connection);
            } catch (RuntimeException error) {
                channel.close();
                failed.accept("Minecraft couldn't start login over the peer connection.");
            }
        });
    }

    static PeerChannel pipeline(PeerTransport.Stream<?> stream, ClientConnection connection) {
        PeerChannel channel = new PeerChannel(stream);
        channel.pipeline().addLast("timeout", new ReadTimeoutHandler(30));
        ClientConnection.addHandlers(channel.pipeline(), connection.getSide(), false, null);
        connection.addFlowControlHandler(channel.pipeline());
        return channel;
    }
}
