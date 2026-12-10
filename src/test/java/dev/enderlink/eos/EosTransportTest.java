package dev.enderlink.eos;

import dev.enderlink.transport.PeerTransport;
import org.junit.jupiter.api.Test;

import java.io.IOException;
import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Random;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicLong;
import java.util.concurrent.atomic.AtomicReference;

import static org.junit.jupiter.api.Assertions.*;

final class EosTransportTest {
    @Test
    void keepsMaximumChunksSeparateWhenNativeQueueIsFull() throws IOException {
        var fixture = new Fixture(true);
        var guest = new AtomicReference<PeerTransport.Stream<String>>();
        var host = new AtomicReference<PeerTransport.Stream<String>>();
        fixture.host.listen(host::set);
        fixture.guest.connect("host", guest::set, fail -> fail(fail));
        fixture.poll(5);
        assertNotNull(host.get());
        assertNotNull(guest.get());

        byte[] payload = new byte[PeerTransport.MAX_CHUNK_BYTES];
        new Random(9).nextBytes(payload);
        fixture.guestIo.blockNextData = true;
        assertTrue(guest.get().send(payload));
        assertTrue(guest.get().send(new byte[]{4, 2}));
        fixture.poll(20);

        assertArrayEquals(payload, host.get().receive());
        assertArrayEquals(new byte[]{4, 2}, host.get().receive());
        assertNull(host.get().receive());
        assertTrue(fixture.guestIo.packetSizes.stream().allMatch(size -> size <= 1170));
    }

    @Test
    void rejectsPeersOutsideTheListenPolicyAndTimesOutCleanly() throws IOException {
        var fixture = new Fixture(false);
        fixture.host.listen(stream -> fail("An unknown EOS user was accepted."));
        var failure = new AtomicReference<String>();
        fixture.guest.connect("host", stream -> fail("An unknown EOS user connected."), failure::set);
        fixture.poll(5);
        assertNull(failure.get());
        fixture.clock.addAndGet(TimeUnit.SECONDS.toNanos(15));
        fixture.poll(1);
        assertTrue(failure.get().contains("connect in time"));
    }

    @Test
    void measuresAuthenticatedRoundTripAndUpdatesTheRouteAndCloseState() throws IOException {
        var fixture = new Fixture(true);
        fixture.clock.set(TimeUnit.SECONDS.toNanos(-2));
        var guest = new AtomicReference<PeerTransport.Stream<String>>();
        fixture.host.listen(stream -> {});
        fixture.guest.connect("host", guest::set, fail -> fail(fail));
        fixture.poll(5);
        assertEquals(PeerTransport.Route.DIRECT, guest.get().currentMetrics().route());
        assertTrue(guest.get().currentMetrics().pingMillis() >= 0);
        fixture.guestIo.listener.route("host", PeerTransport.Route.RELAY);
        assertEquals(PeerTransport.Route.RELAY, guest.get().currentMetrics().route());
        fixture.guestIo.listener.closed("host", 3);
        assertThrows(PeerTransport.ConnectionLost.class, guest.get()::receive);
    }

    @Test
    void validatesFragmentBoundsAndRejectsTruncatedData() {
        byte[] packet = EosStreamFrame.fragment(19, new byte[2000], 0);
        assertEquals(1170, packet.length);
        assertThrows(IOException.class, () -> EosStreamFrame.read(new byte[12]));
        byte[] truncated = java.util.Arrays.copyOf(packet, packet.length - 1);
        assertThrows(IOException.class, () -> EosStreamFrame.read(truncated));
        assertThrows(IOException.class, () -> EosStreamFrame.read(EosStreamFrame.control(EosStreamFrame.OPEN, 0)));
    }

    private static final class Fixture {
        final AtomicLong clock = new AtomicLong(TimeUnit.SECONDS.toNanos(2));
        final FakeIo guestIo = new FakeIo("guest");
        final FakeIo hostIo = new FakeIo("host");
        final EosTransport host;
        final EosTransport guest;

        Fixture(boolean allowed) throws IOException {
            guestIo.other = hostIo;
            hostIo.other = guestIo;
            guest = new EosTransport(guestIo, peer -> false, clock::get);
            host = new EosTransport(hostIo, peer -> allowed && peer.equals("guest"), clock::get);
        }

        void poll(int count) {
            for (int i = 0; i < count; i++) {
                guest.poll();
                clock.addAndGet(TimeUnit.MILLISECONDS.toNanos(3));
                host.poll();
                clock.addAndGet(TimeUnit.MILLISECONDS.toNanos(3));
            }
        }
    }

    private static final class FakeIo implements EosTransport.PacketIo {
        final String local;
        final Map<Byte, ArrayDeque<EosTransport.Packet>> packets = new HashMap<>();
        final List<Integer> packetSizes = new ArrayList<>();
        EosTransport.Listener listener;
        FakeIo other;
        boolean blockNextData;

        FakeIo(String local) { this.local = local; }

        @Override public void register(EosTransport.Listener listener) { this.listener = listener; }
        @Override public boolean accept(String peer) { return true; }

        @Override public boolean send(String peer, byte channel, byte[] bytes, boolean autoConnect) {
            if (autoConnect) {
                if (!other.listener.requested(local)) return true; // EOS queued the offer, but the peer ignored it.
                listener.route(peer, PeerTransport.Route.DIRECT);
                other.listener.route(local, PeerTransport.Route.DIRECT);
            }
            if (channel == EosTransport.DATA_CHANNEL && blockNextData) {
                blockNextData = false;
                return false;
            }
            packetSizes.add(bytes.length);
            other.packets.computeIfAbsent(channel, ignored -> new ArrayDeque<>()).addLast(new EosTransport.Packet(local, bytes));
            return true;
        }

        @Override public EosTransport.Packet receive(byte channel) {
            var queue = packets.get(channel);
            return queue == null ? null : queue.pollFirst();
        }

        @Override public void close(String peer) {}
        @Override public EosTransport.PacketQueue queueInfo() { return new EosTransport.PacketQueue(0, 0, 0, 0); }
        @Override public void relayPolicy(EosTransport.RelayPolicy policy) {}
        @Override public void close() {}
    }
}
