package dev.enderlink.transport;

import io.netty.buffer.ByteBuf;
import io.netty.buffer.Unpooled;
import io.netty.channel.AbstractChannel;
import io.netty.channel.ChannelConfig;
import io.netty.channel.ChannelMetadata;
import io.netty.channel.ChannelOutboundBuffer;
import io.netty.channel.ChannelPromise;
import io.netty.channel.DefaultChannelConfig;
import io.netty.channel.EventLoop;
import io.netty.channel.WriteBufferWaterMark;

import java.io.IOException;
import java.net.SocketAddress;
import java.util.concurrent.ScheduledFuture;
import java.util.concurrent.TimeUnit;

public final class PeerChannel extends AbstractChannel {
    private static final ChannelMetadata METADATA = new ChannelMetadata(false);
    private static final int BATCH_SIZE = 16;
    private static final int MAX_PENDING_BYTES = 32 * 1024 * 1024;

    private final PeerTransport.Stream<?> stream;
    private final SocketAddress peerAddress = new PeerAddress();
    private final ChannelConfig config = new DefaultChannelConfig(this)
            .setWriteBufferWaterMark(new WriteBufferWaterMark(128 * 1024, 512 * 1024));
    private volatile boolean open = true;
    private boolean readPending;
    private ScheduledFuture<?> polling;

    public PeerChannel(PeerTransport.Stream<?> stream) {
        super(null);
        this.stream = stream;
    }

    public void poll() {
        if (!isOpen()) return;
        unsafe().flush();
        try {
            boolean read = false;
            for (int index = 0; index < BATCH_SIZE && isOpen() && (config.isAutoRead() || readPending); index++) {
                byte[] bytes = stream.receive();
                if (bytes == null) break;
                readPending = false;
                read = true;
                pipeline().fireChannelRead(Unpooled.wrappedBuffer(bytes));
            }
            if (read) pipeline().fireChannelReadComplete();
        } catch (IOException error) {
            pipeline().fireExceptionCaught(error);
            close();
        }
    }

    @Override
    protected void doWrite(ChannelOutboundBuffer outbound) throws IOException {
        for (int index = 0; index < BATCH_SIZE; index++) {
            ByteBuf buffer = (ByteBuf) outbound.current();
            if (buffer == null) return;
            if (!buffer.isReadable()) {
                outbound.remove();
                continue;
            }
            byte[] bytes = new byte[Math.min(buffer.readableBytes(), PeerTransport.MAX_CHUNK_BYTES)];
            buffer.getBytes(buffer.readerIndex(), bytes);
            try {
                if (!stream.send(bytes)) return;
            } catch (PeerTransport.ConnectionLost error) {
                pipeline().fireExceptionCaught(error);
                throw error;
            }
            outbound.removeBytes(bytes.length);
        }
    }

    @Override
    protected Object filterOutboundMessage(Object message) throws IOException {
        if (!(message instanceof ByteBuf bytes)) throw new IOException("EnderLink expected encoded Minecraft bytes.");
        if (unsafe().outboundBuffer().totalPendingWriteBytes() + bytes.readableBytes() > MAX_PENDING_BYTES) {
            throw new IOException("The peer connection couldn't keep up with Minecraft traffic.");
        }
        return bytes;
    }

    @Override protected void doBeginRead() { readPending = true; }
    @Override protected void doRegister() {
        stream.markGameplay();
        polling = eventLoop().scheduleWithFixedDelay(this::poll, 0, 2, TimeUnit.MILLISECONDS);
    }
    @Override protected void doClose() {
        open = false;
        if (polling != null) polling.cancel(false);
        stream.close();
    }
    @Override protected void doDisconnect() { doClose(); }
    @Override protected void doBind(SocketAddress address) { throw new UnsupportedOperationException(); }
    @Override protected SocketAddress localAddress0() { return null; }
    @Override protected SocketAddress remoteAddress0() { return peerAddress; }
    @Override protected boolean isCompatible(EventLoop loop) { return true; }
    @Override protected AbstractUnsafe newUnsafe() {
        return new AbstractUnsafe() {
            @Override public void connect(SocketAddress remote, SocketAddress local, ChannelPromise promise) {
                promise.tryFailure(new UnsupportedOperationException("EnderLink channels wrap an established peer stream."));
            }
        };
    }
    @Override public ChannelMetadata metadata() { return METADATA; }
    @Override public ChannelConfig config() { return config; }
    @Override public boolean isOpen() { return open; }
    @Override public boolean isActive() { return open; }

    private static final class PeerAddress extends SocketAddress {
        @Override public String toString() { return "EnderLink peer"; }
    }
}
