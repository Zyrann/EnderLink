package dev.enderlink.client;

import dev.enderlink.transport.PeerTransport;
import io.netty.channel.DefaultEventLoop;
import org.junit.jupiter.api.Test;

import java.util.ArrayDeque;
import java.io.IOException;
import java.util.List;
import java.util.Set;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.TimeUnit;

import static org.junit.jupiter.api.Assertions.*;

class JoinPreflightTest {
    private final Compatibility.Manifest manifest =
            new Compatibility.Manifest("1.21.1", "Fabric", "0.19.2", "0.2", List.of());

    @Test
    void passesOptedInArchiveAcrossChunkBoundaries() throws Exception {
        var guest = new JoinPreflight.Offer(manifest, true, WorldSharing.NO_PACKS);
        byte[] pack = new byte[180_000];
        new java.util.Random(11).nextBytes(pack);
        var host = new JoinPreflight.Offer(manifest, false, pack);
        var outcome = exchange(host, guest);
        assertArrayEquals(pack, outcome.offer.archive());
        assertTrue(outcome.admitted);
    }

    @Test
    void admitsGuestsWhoDeclineTheArchive() throws Exception {
        var anotherLoader = new Compatibility.Manifest("1.21.1", "Fabric", "0.16.14", "0.2", List.of());
        var guest = new JoinPreflight.Offer(anotherLoader, false, WorldSharing.NO_PACKS);
        var host = new JoinPreflight.Offer(manifest, false, new byte[]{1});
        var outcome = exchange(host, guest);
        assertArrayEquals(WorldSharing.NO_PACKS, outcome.offer.archive());
        assertTrue(outcome.admitted);
    }

    @Test
    void promptsForAvailablePacksBeforeSendingBytesOrOpeningMinecraftLogin() throws Exception {
        var guest = new JoinPreflight.Offer(manifest, false, true, WorldSharing.NO_PACKS);
        var host = new JoinPreflight.Offer(manifest, false, new byte[]{1});
        var outcome = exchange(host, guest);
        assertTrue(outcome.offer.packPrompt());
        assertArrayEquals(WorldSharing.NO_PACKS, outcome.offer.archive());
        assertFalse(outcome.admitted);
    }

    @Test
    void skipsThePackPromptWhenTheHostHasNoPacks() throws Exception {
        var guest = new JoinPreflight.Offer(manifest, false, true, WorldSharing.NO_PACKS);
        var host = new JoinPreflight.Offer(manifest, false, WorldSharing.NO_PACKS);
        var outcome = exchange(host, guest);
        assertFalse(outcome.offer.packPrompt());
        assertTrue(outcome.admitted);
    }

    @Test
    void sendsCompatibilityDetailsWithoutAdmittingMismatchedGuest() throws Exception {
        var mismatched = new Compatibility.Manifest("1.21.4", "Fabric", "0.19.2", "0.2", List.of());
        var guest = new JoinPreflight.Offer(mismatched, true, WorldSharing.NO_PACKS);
        var host = new JoinPreflight.Offer(manifest, false, new byte[]{1, 2});
        var outcome = exchange(host, guest);
        assertEquals(manifest, outcome.offer.manifest());
        assertArrayEquals(WorldSharing.NO_PACKS, outcome.offer.archive());
        assertFalse(outcome.admitted);
    }

    @Test
    void sendsClientOnlyRegistryConflictBeforeMinecraftLogin() throws Exception {
        var hostManifest = new Compatibility.Manifest("1.21.1", "Fabric", "0.19.2", "0.2",
                List.of(), Set.of("meteorplus"));
        var guest = new JoinPreflight.Offer(manifest, true, WorldSharing.NO_PACKS);
        var host = new JoinPreflight.Offer(hostManifest, false, new byte[]{1, 2});
        var outcome = exchange(host, guest);

        assertFalse(outcome.admitted);
        assertArrayEquals(WorldSharing.NO_PACKS, outcome.offer.archive());
        assertTrue(outcome.offer.manifest().compare(manifest).message().contains("meteorplus"));
    }

    @Test
    void consumesTheRouteProofBeforeReadingTheCompatibilityFrame() throws Exception {
        var guest = new JoinPreflight.Offer(manifest, false, WorldSharing.NO_PACKS);
        var host = new JoinPreflight.Offer(manifest, false, WorldSharing.NO_PACKS);
        byte[] proof = {1, 2, 3, 4};
        var handled = new java.util.concurrent.atomic.AtomicInteger();
        var outcome = exchange(host, guest, proof, packet -> {
            if (!java.util.Arrays.equals(proof, packet)) return false;
            handled.incrementAndGet();
            return true;
        });
        assertTrue(outcome.admitted);
        assertEquals(1, handled.get());
    }

    @Test
    void explainsAHostThatClosesBeforeSendingCompatibilityDetails() throws Exception {
        var guest = new JoinPreflight.Offer(manifest, false, WorldSharing.NO_PACKS);
        var stream = new Stream() {
            @Override public boolean send(byte[] bytes) { return true; }
            @Override public byte[] receive() throws IOException { throw new IOException("The Steam connection has closed."); }
        };
        var loop = new DefaultEventLoop();
        var failed = new CompletableFuture<String>();
        try {
            loop.execute(() -> JoinPreflight.run(loop, stream, guest, false,
                    ignored -> failed.completeExceptionally(new AssertionError("Legacy host unexpectedly admitted")),
                    failed::complete));
            String reason = failed.get(3, TimeUnit.SECONDS);
            assertTrue(reason.contains("compatibility check"));
            assertTrue(reason.contains("same EnderLink version"));
        } finally {
            loop.shutdownGracefully(0, 0, TimeUnit.SECONDS).syncUninterruptibly();
        }
    }

    private static Outcome exchange(JoinPreflight.Offer host, JoinPreflight.Offer guest) throws Exception {
        return exchange(host, guest, null, ignored -> false);
    }

    private static Outcome exchange(JoinPreflight.Offer host, JoinPreflight.Offer guest, byte[] proof,
                                    java.util.function.Predicate<byte[]> receiveProof) throws Exception {
        var hostStream = new Stream();
        var guestStream = new Stream();
        hostStream.peer = guestStream;
        guestStream.peer = hostStream;
        var loop = new DefaultEventLoop();
        var hostFinished = new CompletableFuture<JoinPreflight.Offer>();
        var guestFinished = new CompletableFuture<JoinPreflight.Offer>();
        try {
            loop.execute(() -> {
                if (proof != null) hostStream.messages.add(proof);
                JoinPreflight.run(loop, hostStream, host, true, hostFinished::complete,
                        reason -> hostFinished.completeExceptionally(new AssertionError(reason)), receiveProof);
                JoinPreflight.run(loop, guestStream, guest, false, guestFinished::complete,
                        reason -> guestFinished.completeExceptionally(new AssertionError(reason)));
            });
            return new Outcome(guestFinished.get(3, TimeUnit.SECONDS), hostFinished.isDone());
        } finally {
            loop.shutdownGracefully(0, 0, TimeUnit.SECONDS).syncUninterruptibly();
        }
    }

    private record Outcome(JoinPreflight.Offer offer, boolean admitted) {}

    private static class Stream implements PeerTransport.Stream<String> {
        private final ArrayDeque<byte[]> messages = new ArrayDeque<>();
        private boolean blocked = true;
        private Stream peer;

        @Override public boolean send(byte[] bytes) {
            if (blocked) {
                blocked = false;
                return false;
            }
            assertTrue(bytes.length <= PeerTransport.MAX_CHUNK_BYTES);
            peer.messages.add(bytes);
            return true;
        }
        @Override public byte[] receive() throws IOException { return messages.poll(); }
        @Override public String remotePeer() { return "test"; }
        @Override public void close() {}
    }
}
