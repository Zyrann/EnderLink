package dev.enderlink.client;

import com.google.gson.Gson;
import dev.enderlink.transport.PeerTransport;
import io.netty.channel.EventLoop;

import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.io.DataInputStream;
import java.io.DataOutputStream;
import java.io.IOException;
import java.nio.ByteBuffer;
import java.nio.charset.StandardCharsets;
import java.util.Arrays;
import java.util.concurrent.TimeUnit;
import java.util.function.Consumer;
import java.util.function.Predicate;

/** Versioned frames exchanged over an admitted peer stream before handing it to Netty. */
final class JoinPreflight {
    private static final int MAGIC = 0x454c5003;
    private static final int MAX_MANIFEST = 512 * 1024;
    private static final int MAX_FRAME = MAX_MANIFEST + WorldSharing.MAX_ARCHIVE + 32;
    private static final Gson JSON = new Gson();

    record Offer(Compatibility.Manifest manifest, boolean acceptsPacks, boolean packPrompt, byte[] archive) {
        Offer(Compatibility.Manifest manifest, boolean acceptsPacks, byte[] archive) {
            this(manifest, acceptsPacks, false, archive);
        }
    }

    static void run(EventLoop loop, PeerTransport.Stream<?> stream, Offer local, boolean host,
                    Consumer<Offer> finished, Consumer<String> failed) {
        run(loop, stream, local, host, finished, failed, ignored -> false);
    }

    static void run(EventLoop loop, PeerTransport.Stream<?> stream, Offer local, boolean host,
                    Consumer<Offer> finished, Consumer<String> failed, Predicate<byte[]> routeProof) {
        var exchange = new Exchange(loop, stream, local, host, finished, failed, routeProof);
        exchange.poll();
    }

    private static byte[] encode(Offer offer) throws IOException {
        var body = new ByteArrayOutputStream();
        try (var output = new DataOutputStream(body)) {
            output.writeInt(MAGIC);
            output.writeByte((offer.acceptsPacks ? 1 : 0) | (offer.packPrompt ? 2 : 0));
            write(output, JSON.toJson(offer.manifest).getBytes(StandardCharsets.UTF_8), MAX_MANIFEST);
            write(output, offer.archive, WorldSharing.MAX_ARCHIVE);
        }
        byte[] bytes = body.toByteArray();
        return ByteBuffer.allocate(4 + bytes.length).putInt(bytes.length).put(bytes).array();
    }

    private static void write(DataOutputStream output, byte[] bytes, int limit) throws IOException {
        if (bytes.length > limit) throw new IOException("EnderLink's world information exceeds the join size limit.");
        output.writeInt(bytes.length);
        output.write(bytes);
    }

    private static byte[] read(DataInputStream input, int limit) throws IOException {
        int length = input.readInt();
        if (length < 0 || length > limit || length > input.available()) throw new IOException("Invalid join data size.");
        return input.readNBytes(length);
    }

    private static Offer decode(byte[] body) throws IOException {
        try (var input = new DataInputStream(new ByteArrayInputStream(body))) {
            if (input.readInt() != MAGIC) throw new IOException("Use the same EnderLink release as the host.");
            int consent = input.readUnsignedByte();
            var manifest = JSON.fromJson(new String(read(input, MAX_MANIFEST), StandardCharsets.UTF_8),
                    Compatibility.Manifest.class);
            var archive = read(input, WorldSharing.MAX_ARCHIVE);
            if (input.available() != 0 || manifest == null || consent > 2) {
                throw new IOException("The peer sent invalid EnderLink join information.");
            }
            return new Offer(manifest, consent == 1, consent == 2, archive);
        } catch (RuntimeException error) {
            throw new IOException("The peer sent invalid EnderLink join information.", error);
        }
    }

    private static final class Exchange {
        private final EventLoop loop;
        private final PeerTransport.Stream<?> stream;
        private final Offer local;
        private final boolean host;
        private final Consumer<Offer> finished;
        private final Consumer<String> failed;
        private final Predicate<byte[]> routeProof;
        private final long deadline = System.nanoTime() + TimeUnit.MINUTES.toNanos(3);
        private long lastProgress = System.nanoTime();
        private byte[] incoming;
        private int received;
        private byte[] outgoing;
        private int sent;
        private Offer peer;
        private boolean rejecting;
        private boolean awaitingPackChoice;
        private boolean awaitingRejectionRead;
        private boolean proofSeen;

        Exchange(EventLoop loop, PeerTransport.Stream<?> stream, Offer local, boolean host,
                 Consumer<Offer> finished, Consumer<String> failed, Predicate<byte[]> routeProof) {
            this.loop = loop;
            this.stream = stream;
            this.local = local;
            this.host = host;
            this.finished = finished;
            this.failed = failed;
            this.routeProof = routeProof;
        }

        void poll() {
            if (awaitingRejectionRead) {
                drainRejection();
                return;
            }
            try {
                long now = System.nanoTime();
                if (now - deadline >= 0 || now - lastProgress >= TimeUnit.SECONDS.toNanos(25)) {
                    throw new IOException("The compatibility check timed out. Check that both players use the same EnderLink version and reopen world sharing.");
                }
                if (!host && outgoing == null) outgoing = encode(local);
                if ((!host || peer != null) && !send()) {
                    again();
                    return;
                }
                if (peer == null && !receive()) {
                    again();
                    return;
                }
                if (host && outgoing == null) {
                    if (peer.archive.length != 0) throw new IOException("The guest sent an unexpected resource pack archive.");
                    rejecting = !local.manifest.compare(peer.manifest).ok();
                    awaitingPackChoice = !rejecting && peer.packPrompt && local.archive.length != 0;
                    var archive = peer.acceptsPacks && !rejecting ? local.archive : WorldSharing.NO_PACKS;
                    outgoing = encode(new Offer(local.manifest, false, awaitingPackChoice, archive));
                    if (!send()) {
                        again();
                        return;
                    }
                }
                if (rejecting || awaitingPackChoice) {
                    awaitingRejectionRead = true;
                    drainRejection();
                    return;
                }
                if (!host && (peer.acceptsPacks || (peer.packPrompt && !local.packPrompt)
                        || (!local.acceptsPacks && peer.archive.length != 0))) {
                    throw new IOException("The host sent resource packs you didn't choose to accept.");
                }
            } catch (IOException error) {
                stream.close();
                failed.accept(error.getMessage());
                return;
            }
            finished.accept(peer);
        }

        private void again() { loop.schedule(this::poll, 5, TimeUnit.MILLISECONDS); }

        private void drainRejection() {
            // The guest closes after reading the compatibility details. Give poor relay links time to deliver them.
            try {
                if (System.nanoTime() - lastProgress < TimeUnit.SECONDS.toNanos(25) && stream.receive() == null) {
                    loop.schedule(this::poll, 100, TimeUnit.MILLISECONDS);
                    return;
                }
            } catch (IOException disconnected) {
                // The peer finished or disconnected.
            }
            stream.close();
        }

        private boolean send() throws IOException {
            for (int i = 0; i < 16 && sent < outgoing.length; i++) {
                int end = Math.min(outgoing.length, sent + PeerTransport.MAX_CHUNK_BYTES);
                try {
                    if (!stream.send(Arrays.copyOfRange(outgoing, sent, end))) return false;
                } catch (IOException error) {
                    throw interrupted(error);
                }
                sent = end;
                lastProgress = System.nanoTime();
            }
            return sent == outgoing.length;
        }

        private boolean receive() throws IOException {
            for (int i = 0; i < 16; i++) {
                byte[] chunk;
                try {
                    chunk = stream.receive();
                } catch (IOException error) {
                    throw interrupted(error);
                }
                if (chunk == null) return false;
                lastProgress = System.nanoTime();
                if (host && !proofSeen && incoming == null && routeProof.test(chunk)) {
                    proofSeen = true;
                    continue;
                }
                int offset = 0;
                if (incoming == null) {
                    if (chunk.length < 4) throw new IOException("Use the same EnderLink release as the host.");
                    int length = ByteBuffer.wrap(chunk).getInt();
                    int limit = host ? MAX_MANIFEST + 32 : MAX_FRAME;
                    if (length < 13 || length > limit) throw new IOException("Use the same EnderLink release as the host.");
                    incoming = new byte[length];
                    offset = 4;
                }
                int count = chunk.length - offset;
                if (count > incoming.length - received) throw new IOException("The peer sent too much join data.");
                System.arraycopy(chunk, offset, incoming, received, count);
                received += count;
                if (received == incoming.length) {
                    peer = decode(incoming);
                    return true;
                }
            }
            return false;
        }

        private IOException interrupted(IOException error) {
            String help = incoming == null
                    ? " Check that both players use the same EnderLink version and that sharing is open."
                    : " Ask the host to reopen sharing and try again.";
            return new IOException("The connection ended during the compatibility check. " + error.getMessage() + help, error);
        }
    }
}
