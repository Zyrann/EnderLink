package dev.enderlink.transport;

import net.minecraft.network.ClientConnection;
import net.minecraft.network.NetworkSide;

/** Marks the Minecraft client endpoint of an EnderLink connection. */
public final class GuestConnection extends ClientConnection {
    public GuestConnection() { super(NetworkSide.CLIENTBOUND); }
}
