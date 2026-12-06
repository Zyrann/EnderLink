package dev.enderlink.transport;

import net.minecraft.network.ClientConnection;
import net.minecraft.network.NetworkSide;

/** Marks connections whose underlying network is an EnderLink peer stream. */
public final class PeerConnection extends ClientConnection {
    public PeerConnection(NetworkSide side) {
        super(side);
    }
}
