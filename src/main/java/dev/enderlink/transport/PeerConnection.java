package dev.enderlink.transport;

import com.mojang.authlib.GameProfile;
import net.minecraft.network.ClientConnection;
import net.minecraft.network.NetworkSide;

import java.util.UUID;

/** Marks connections whose underlying network is an EnderLink peer stream. */
public final class PeerConnection extends ClientConnection {
    private final UUID profileId;
    private final PeerIdentity peer;
    private final boolean allowOffline;

    public PeerConnection(NetworkSide side, long authenticatedSteamId) {
        this(side, authenticatedSteamId, true);
    }

    public PeerConnection(NetworkSide side, long authenticatedSteamId, boolean allowOffline) {
        this(side, PeerIdentity.steam(authenticatedSteamId), allowOffline);
    }

    public PeerConnection(NetworkSide side, PeerIdentity peer, boolean allowOffline) {
        super(side);
        this.peer = peer;
        this.allowOffline = allowOffline;
        profileId = peer.uuid();
    }

    public GameProfile profile(String name) { return new GameProfile(profileId, name); }
    public PeerIdentity peer() { return peer; }
    public boolean allowOffline() { return allowOffline; }
}
