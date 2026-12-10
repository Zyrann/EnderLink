package dev.enderlink.transport;

import io.netty.channel.ChannelHandlerContext;
import io.netty.handler.timeout.ReadTimeoutException;
import net.minecraft.network.ClientConnection;
import net.minecraft.network.NetworkSide;
import net.minecraft.network.packet.Packet;
import net.minecraft.network.packet.s2c.common.DisconnectS2CPacket;
import net.minecraft.network.packet.s2c.login.LoginDisconnectS2CPacket;
import net.minecraft.text.Text;
import net.minecraft.text.TranslatableTextContent;

/** Marks the Minecraft client endpoint of an EnderLink connection. */
public final class GuestConnection extends ClientConnection {
    private volatile boolean retryableDrop;
    private volatile boolean suppressReconnect;

    public GuestConnection() { super(NetworkSide.CLIENTBOUND); }

    public boolean droppedUnexpectedly() { return retryableDrop && !suppressReconnect; }

    public void suppressReconnect() { suppressReconnect = true; }

    @Override
    public void disconnect(Text reason) {
        if (reason.getContent() instanceof TranslatableTextContent content
                && content.getKey().equals("multiplayer.status.quitting")) suppressReconnect();
        super.disconnect(reason);
    }

    @Override
    protected void channelRead0(ChannelHandlerContext context, Packet<?> packet) {
        if (packet instanceof DisconnectS2CPacket || packet instanceof LoginDisconnectS2CPacket) suppressReconnect();
        super.channelRead0(context, packet);
    }

    @Override
    public void exceptionCaught(ChannelHandlerContext context, Throwable error) {
        if (error instanceof PeerTransport.ConnectionLost) {
            retryableDrop = true;
            disconnect(Text.literal(error.getMessage()));
            return;
        }
        if (error instanceof ReadTimeoutException) {
            retryableDrop = true;
        }
        super.exceptionCaught(context, error);
    }
}
