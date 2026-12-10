package dev.enderlink.client;

import dev.enderlink.transport.PeerTransport;
import dev.enderlink.world.HandoffArchive;
import io.netty.channel.EventLoop;

import java.io.IOException;
import java.io.InputStream;
import java.nio.ByteBuffer;
import java.nio.channels.FileChannel;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardOpenOption;
import java.time.Duration;
import java.util.HashSet;
import java.util.HexFormat;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.TimeUnit;
import java.util.function.Consumer;

final class HostPassStream {
    private static final int PREFIX = 16 + 8 + 64 + 4;
    private static final int MAX_MEMBERS = 16;
    private static final long IDLE_LIMIT = Duration.ofSeconds(40).toNanos();
    private static final long TOTAL_LIMIT = Duration.ofMinutes(11).toNanos();
    private static final long IMPORT_LIMIT = Duration.ofMinutes(4).toNanos();

    record Header(UUID id, long size, String hash, Set<Long> members) {
        byte[] encode() {
            var output = ByteBuffer.allocate(PREFIX + members.size() * Long.BYTES);
            output.putLong(id.getMostSignificantBits()).putLong(id.getLeastSignificantBits()).putLong(size)
                    .put(HexFormat.of().parseHex(hash)).putInt(members.size());
            members.forEach(output::putLong);
            return output.array();
        }

        static Header decode(byte[] bytes, UUID id) throws IOException {
            if (bytes.length < PREFIX || bytes.length > PREFIX + MAX_MEMBERS * Long.BYTES) {
                throw new IOException("Invalid world handoff header.");
            }
            var buffer = ByteBuffer.wrap(bytes);
            var token = new UUID(buffer.getLong(), buffer.getLong());
            long size = buffer.getLong();
            byte[] hash = new byte[64];
            buffer.get(hash);
            int count = buffer.getInt();
            if (!token.equals(id) || size <= 0 || size > HandoffArchive.MAX_ARCHIVE
                    || count < 0 || count > MAX_MEMBERS || buffer.remaining() != count * Long.BYTES) {
                throw new IOException("The handoff doesn't match the accepted invitation.");
            }
            var members = new HashSet<Long>();
            while (buffer.hasRemaining()) {
                long peer = buffer.getLong();
                if (peer == 0 || !members.add(peer)) throw new IOException("Invalid handoff membership list.");
            }
            return new Header(token, size, HexFormat.of().formatHex(hash), Set.copyOf(members));
        }
    }

    private HostPassStream() {}

    static void send(EventLoop loop, PeerTransport.Stream<Long> stream, Path archive, Header header,
                     Runnable done, Consumer<String> failed) {
        try {
            var input = Files.newInputStream(archive);
            new Transfer(loop, stream, failed) {
                byte[] pending = header.encode();
                boolean waitingForReceipt;

                @Override boolean step() throws IOException {
                    if (waitingForReceipt) {
                        byte[] reply = stream.receive();
                        if (reply == null) return false;
                        if (reply.length != 1 || reply[0] != 1) throw new IOException("The receiving player could not import the save.");
                        done.run();
                        return true;
                    }
                    if (!stream.send(pending)) return false;
                    activity();
                    pending = input.readNBytes(PeerTransport.MAX_CHUNK_BYTES);
                    waitingForReceipt = pending.length == 0;
                    return false;
                }

                @Override void closeFile() throws IOException { input.close(); }
                @Override long idleLimit() { return waitingForReceipt ? IMPORT_LIMIT : IDLE_LIMIT; }
            }.run();
        } catch (IOException error) {
            stream.close();
            failed.accept("Couldn't read the saved world for handoff.");
        }
    }

    static void receive(EventLoop loop, PeerTransport.Stream<Long> stream, UUID id, Path destination,
                        Consumer<Header> downloaded, Consumer<String> failed) {
        try {
            var output = FileChannel.open(destination, StandardOpenOption.WRITE, StandardOpenOption.CREATE_NEW);
            new Transfer(loop, stream, failed) {
                Header header;
                long remaining;

                @Override boolean step() throws IOException {
                    byte[] chunk = stream.receive();
                    if (chunk == null) return false;
                    activity();
                    if (header == null) {
                        header = Header.decode(chunk, id);
                        remaining = header.size();
                        return false;
                    }
                    if (chunk.length == 0 || chunk.length > remaining) throw new IOException("The handoff data exceeds the advertised size.");
                    var buffer = ByteBuffer.wrap(chunk);
                    while (buffer.hasRemaining()) output.write(buffer);
                    remaining -= chunk.length;
                    if (remaining != 0) return false;
                    output.force(true);
                    output.close();
                    downloaded.accept(header);
                    return true;
                }

                @Override void closeFile() throws IOException { output.close(); }
                @Override boolean keepStreamOpen() { return true; }
            }.run();
        } catch (IOException error) {
            stream.close();
            failed.accept("Couldn't write the incoming world. Check free disk space.");
        }
    }

    private abstract static class Transfer implements Runnable {
        final EventLoop loop;
        final PeerTransport.Stream<Long> stream;
        final Consumer<String> failed;
        final long started = System.nanoTime();
        long last = started;

        Transfer(EventLoop loop, PeerTransport.Stream<Long> stream, Consumer<String> failed) {
            this.loop = loop;
            this.stream = stream;
            this.failed = failed;
        }

        abstract boolean step() throws IOException;
        abstract void closeFile() throws IOException;
        boolean keepStreamOpen() { return false; }
        long idleLimit() { return IDLE_LIMIT; }
        void activity() { last = System.nanoTime(); }

        @Override public void run() {
            try {
                long now = System.nanoTime();
                if (now - started >= TOTAL_LIMIT || now - last >= idleLimit()) throw new IOException("The world handoff timed out.");
                for (int chunk = 0; chunk < 8; chunk++) {
                    long before = last;
                    if (step()) {
                        closeFile();
                        if (!keepStreamOpen()) stream.close();
                        return;
                    }
                    if (last == before) break;
                }
                loop.schedule(this, 8, TimeUnit.MILLISECONDS);
            } catch (IOException | RuntimeException error) {
                stream.close();
                try { closeFile(); } catch (IOException ignored) { }
                failed.accept(error.getMessage() == null ? "The world handoff stopped." : error.getMessage());
            }
        }
    }
}
