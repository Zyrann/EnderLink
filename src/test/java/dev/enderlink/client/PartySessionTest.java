package dev.enderlink.client;

import dev.enderlink.transport.PeerTransport;
import io.netty.channel.DefaultEventLoop;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayDeque;
import java.util.List;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.TimeUnit;

import static org.junit.jupiter.api.Assertions.*;

final class PartySessionTest {
    @Test
    void recommendsTheHostWithTheLowestWorstRoute() {
        var result = PartySession.rank(List.of(1L, 2L, 3L), List.of(
                new PartySession.Link(1, 2, 24), new PartySession.Link(1, 3, 81), new PartySession.Link(2, 3, 42)));
        assertEquals(2L, result.getFirst().peer());
        assertEquals(42, result.getFirst().worst());
    }

    @Test
    void incompleteRoutesCannotProduceARecommendation() {
        assertTrue(PartySession.rank(List.of(1L, 2L, 3L), List.of(new PartySession.Link(1, 2, 24))).isEmpty());
        assertTrue(PartySession.rank(List.of(1L, 2L), List.of(new PartySession.Link(1, 2, -1))).isEmpty());
    }

    @Test
    void handoffHeaderBindsTheEntireArchiveToTheAcceptedInvitation() throws IOException {
        UUID id = UUID.randomUUID();
        var sent = new HostPassStream.Header(id, 16384, "2a".repeat(64), Set.of(123L, 456L));
        assertEquals(sent, HostPassStream.Header.decode(sent.encode(), id));
        assertThrows(IOException.class, () -> HostPassStream.Header.decode(sent.encode(), UUID.randomUUID()));
        assertThrows(IOException.class, () ->
                HostPassStream.Header.decode(new HostPassStream.Header(id, Long.MAX_VALUE, sent.hash(), Set.of()).encode(), id));
    }

    @Test
    void sendsMultipleChunksAndWaitsForAnImportReceipt(@TempDir Path folder) throws Exception {
        byte[] data = new byte[PeerTransport.MAX_CHUNK_BYTES * 2 + 13];
        new java.util.Random(41).nextBytes(data);
        Path input = Files.write(folder.resolve("original.zip"), data);
        Path output = folder.resolve("received.zip");
        UUID id = UUID.randomUUID();
        var header = new HostPassStream.Header(id, data.length, Compatibility.sha512(input), Set.of(123L));
        var sent = new CompletableFuture<Void>();
        var received = new CompletableFuture<HostPassStream.Header>();
        var sender = new LoopStream();
        var receiver = new LoopStream();
        sender.partner = receiver;
        receiver.partner = sender;
        var loop = new DefaultEventLoop();
        try {
            loop.execute(() -> {
                HostPassStream.receive(loop, receiver, id, output, received::complete,
                        failure -> received.completeExceptionally(new IOException(failure)));
                HostPassStream.send(loop, sender, input, header, () -> sent.complete(null),
                        failure -> sent.completeExceptionally(new IOException(failure)));
            });
            assertEquals(header, received.get(3, TimeUnit.SECONDS));
            assertArrayEquals(data, Files.readAllBytes(output));
            assertFalse(sent.isDone());
            loop.execute(() -> receiver.send(new byte[]{1}));
            sent.get(3, TimeUnit.SECONDS);
        } finally {
            loop.shutdownGracefully(0, 0, TimeUnit.SECONDS).syncUninterruptibly();
        }
    }

    private static final class LoopStream implements PeerTransport.Stream<Long> {
        private final ArrayDeque<byte[]> packets = new ArrayDeque<>();
        private LoopStream partner;
        @Override public boolean send(byte[] bytes) { partner.packets.addLast(bytes.clone()); return true; }
        @Override public byte[] receive() { return packets.pollFirst(); }
        @Override public Long remotePeer() { return 123L; }
        @Override public void close() {}
    }
}
