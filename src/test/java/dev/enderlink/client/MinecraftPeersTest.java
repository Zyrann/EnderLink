package dev.enderlink.client;

import dev.enderlink.transport.PeerTransport;
import io.netty.channel.DefaultEventLoop;
import net.minecraft.SharedConstants;
import net.minecraft.network.ClientConnection;
import net.minecraft.network.DisconnectionInfo;
import net.minecraft.network.NetworkSide;
import net.minecraft.network.encryption.NetworkEncryptionUtils;
import net.minecraft.network.listener.ServerHandshakePacketListener;
import net.minecraft.network.listener.ServerLoginPacketListener;
import net.minecraft.network.packet.c2s.common.CookieResponseC2SPacket;
import net.minecraft.network.packet.c2s.handshake.ConnectionIntent;
import net.minecraft.network.packet.c2s.handshake.HandshakeC2SPacket;
import net.minecraft.network.packet.c2s.login.EnterConfigurationC2SPacket;
import net.minecraft.network.packet.c2s.login.LoginHelloC2SPacket;
import net.minecraft.network.packet.c2s.login.LoginKeyC2SPacket;
import net.minecraft.network.packet.c2s.login.LoginQueryResponseC2SPacket;
import net.minecraft.network.state.LoginStates;
import org.junit.jupiter.api.Test;

import javax.crypto.Cipher;
import java.util.ArrayDeque;
import java.util.Arrays;
import java.util.Queue;
import java.util.UUID;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.TimeUnit;

import static org.junit.jupiter.api.Assertions.*;

final class MinecraftPeersTest {
    @Test
    void vanillaLoginPacketCrossesEncryptedCompressedChannel() throws Exception {
        SharedConstants.createGameVersion();
        var loop = new DefaultEventLoop();
        var serverWire = new ArrayDeque<byte[]>();
        var clientWire = new ArrayDeque<byte[]>();
        var server = new ClientConnection(NetworkSide.SERVERBOUND);
        var client = new ClientConnection(NetworkSide.CLIENTBOUND);
        var serverChannel = MinecraftPeers.pipeline(stream(serverWire, clientWire), server);
        var clientChannel = MinecraftPeers.pipeline(stream(clientWire, serverWire), client);
        var expected = new LoginHelloC2SPacket("EnderLinkTest", new UUID(0L, 2L));
        var delivered = new CompletableFuture<LoginHelloC2SPacket>();
        var receivedHandshake = new CompletableFuture<HandshakeC2SPacket>();
        var key = NetworkEncryptionUtils.generateSecretKey();
        var login = new ServerLoginPacketListener() {
            @Override public void onHello(LoginHelloC2SPacket packet) { delivered.complete(packet); }
            @Override public void onKey(LoginKeyC2SPacket packet) { fail("Unexpected login key"); }
            @Override public void onQueryResponse(LoginQueryResponseC2SPacket packet) { fail("Unexpected query response"); }
            @Override public void onEnterConfiguration(EnterConfigurationC2SPacket packet) { fail("Unexpected config entry"); }
            @Override public void onCookieResponse(CookieResponseC2SPacket packet) { fail("Unexpected cookie response"); }
            @Override public boolean isConnectionOpen() { return server.isOpen(); }
            @Override public void onDisconnected(DisconnectionInfo info) {
                delivered.completeExceptionally(new AssertionError(info.reason().getString()));
            }
        };
        server.setInitialPacketListener(new ServerHandshakePacketListener() {
            @Override public void onHandshake(HandshakeC2SPacket packet) {
                server.transitionOutbound(LoginStates.S2C);
                server.transitionInbound(LoginStates.C2S, login);
                receivedHandshake.complete(packet);
            }
            @Override public boolean isConnectionOpen() { return server.isOpen(); }
            @Override public void onDisconnected(DisconnectionInfo info) {
                receivedHandshake.completeExceptionally(new AssertionError(info.reason().getString()));
            }
        });
        try {
            loop.register(serverChannel).syncUninterruptibly();
            loop.register(clientChannel).syncUninterruptibly();
            var handshake = new HandshakeC2SPacket(SharedConstants.getProtocolVersion(), "enderlink.invalid", 25565, ConnectionIntent.LOGIN);
            client.send(handshake);
            assertEquals(handshake, receivedHandshake.get(5, TimeUnit.SECONDS));
            loop.submit(() -> {
                assertFalse(server.isLocal());
                assertFalse(client.isLocal());
                client.transitionOutbound(LoginStates.C2S);
                for (var connection : new ClientConnection[] {server, client}) {
                    connection.setCompressionThreshold(1, true);
                    connection.setupEncryption(NetworkEncryptionUtils.cipherFromKey(Cipher.DECRYPT_MODE, key),
                            NetworkEncryptionUtils.cipherFromKey(Cipher.ENCRYPT_MODE, key));
                }
                client.send(expected);
                return null;
            }).syncUninterruptibly();
            assertEquals(expected, delivered.get(5, TimeUnit.SECONDS));
        } finally {
            serverChannel.close().syncUninterruptibly();
            clientChannel.close().syncUninterruptibly();
            loop.shutdownGracefully(0, 0, TimeUnit.SECONDS).syncUninterruptibly();
        }
    }

    private static PeerTransport.Stream<String> stream(Queue<byte[]> inbound, Queue<byte[]> outbound) {
        return new PeerTransport.Stream<>() {
            @Override public boolean send(byte[] bytes) {
                for (int index = 0; index < bytes.length; index += 7) {
                    outbound.add(Arrays.copyOfRange(bytes, index, Math.min(index + 7, bytes.length)));
                }
                return true;
            }

            @Override public byte[] receive() { return inbound.poll(); }
            @Override public String remotePeer() { return "peer"; }
            @Override public void close() {}
        };
    }
}
