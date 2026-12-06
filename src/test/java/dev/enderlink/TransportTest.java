package dev.enderlink;

import dev.enderlink.steam.SteamAppId;
import dev.enderlink.transport.JoinCode;
import dev.enderlink.transport.PeerChannel;
import dev.enderlink.transport.PeerConnection;
import dev.enderlink.transport.PeerTransport;
import io.netty.buffer.Unpooled;
import io.netty.channel.DefaultEventLoop;
import net.minecraft.network.NetworkSide;
import org.junit.jupiter.api.Test;
import java.util.ArrayList;
import java.util.Arrays;

final class TransportTest {
    @Test
    void validatesAppId() {
        check(SteamAppId.parse("4294967295") == -1, "Unsigned AppID must preserve its native bits");
        rejects(() -> SteamAppId.parse("0"));
        rejects(() -> SteamAppId.parse("4294967296"));
        rejects(() -> SteamAppId.parse("-1"));
    }

    @Test
    void validatesJoinCode() {
        JoinCode code = new JoinCode(76561198000000000L, 0x1122334455667788L);
        check(code.equals(JoinCode.parse(code.toString())), "Join code round trip");
        rejects(() -> JoinCode.parse("arbitrary text"));
    }

    @Test
    void steamIdentitySurvivesMinecraftNameChanges() {
        var first = new PeerConnection(NetworkSide.SERVERBOUND, 76561198000000001L);
        var second = new PeerConnection(NetworkSide.SERVERBOUND, 76561198000000002L);
        var alice = first.profile("Alice");
        var renamed = first.profile("Alicia");
        var anotherAlice = second.profile("Alice");
        check(alice.getId().equals(renamed.getId()), "Renaming must preserve Steam-linked player data");
        check(!alice.getId().equals(anotherAlice.getId()), "A chosen name cannot copy another Steam player's identity");
        check(renamed.getName().equals("Alicia"), "Preserve the player's chosen Minecraft name");
    }

    @Test
    void preservesBytesAcrossBackpressure() {
        var loop = new DefaultEventLoop();
        byte[] expected = new byte[160_000];
        new java.util.Random(42).nextBytes(expected);
        var sent = new ArrayList<byte[]>();
        var stream = new PeerTransport.Stream<String>() {
            boolean blocked = true;

            @Override public boolean send(byte[] bytes) {
                if (blocked) return false;
                sent.add(bytes);
                return true;
            }

            @Override public byte[] receive() { return null; }
            @Override public String remotePeer() { return "peer"; }
            @Override public void close() {}
        };
        var channel = new PeerChannel(stream);
        try {
            loop.register(channel).syncUninterruptibly();
            loop.submit(() -> {
                var write = channel.writeAndFlush(Unpooled.wrappedBuffer(expected));
                check(!write.isDone(), "A blocked send should remain pending");
                stream.blocked = false;
                channel.poll();
                check(write.isSuccess(), "Polling should finish the pending write");
                var received = new java.io.ByteArrayOutputStream();
                sent.forEach(received::writeBytes);
                check(Arrays.equals(expected, received.toByteArray()), "A large write must arrive in order without loss");
            }).syncUninterruptibly();
        } finally {
            channel.close().syncUninterruptibly();
            loop.shutdownGracefully(0, 0, java.util.concurrent.TimeUnit.SECONDS).syncUninterruptibly();
        }
    }

    private static void rejects(Runnable action) {
        try {
            action.run();
        } catch (IllegalArgumentException expected) {
            return;
        }
        throw new AssertionError("Expected invalid input to be rejected");
    }

    private static void check(boolean result, String message) {
        if (!result) throw new AssertionError(message);
    }
}
