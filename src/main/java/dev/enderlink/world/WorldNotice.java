package dev.enderlink.world;

import net.minecraft.network.RegistryByteBuf;
import net.minecraft.network.codec.PacketCodec;
import net.minecraft.network.codec.PacketCodecs;
import net.minecraft.network.packet.CustomPayload;
import net.minecraft.util.Identifier;

public record WorldNotice(String type, String body) implements CustomPayload {
    public static final Id<WorldNotice> ID = new Id<>(Identifier.of("enderlink", "world_notice"));
    public static final PacketCodec<RegistryByteBuf, WorldNotice> CODEC = PacketCodec.tuple(
            PacketCodecs.string(16), WorldNotice::type, PacketCodecs.string(8192), WorldNotice::body, WorldNotice::new);

    @Override public Id<WorldNotice> getId() { return ID; }
}
