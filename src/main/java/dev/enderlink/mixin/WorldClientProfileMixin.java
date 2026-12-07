package dev.enderlink.mixin;

import net.minecraft.client.MinecraftClient;
import net.minecraft.client.network.AbstractClientPlayerEntity;
import net.minecraft.client.network.PlayerListEntry;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Shadow;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;

@Mixin(AbstractClientPlayerEntity.class)
abstract class WorldClientProfileMixin {
    @Shadow private PlayerListEntry playerListEntry;

    @Inject(method = "getPlayerListEntry", at = @At("HEAD"))
    private void enderlink$refreshRenamedEntry(CallbackInfoReturnable<PlayerListEntry> callback) {
        var player = (AbstractClientPlayerEntity) (Object) this;
        if (playerListEntry == null || playerListEntry.getProfile().getName().equals(player.getGameProfile().getName())) return;
        var handler = MinecraftClient.getInstance().getNetworkHandler();
        if (handler != null) playerListEntry = handler.getPlayerListEntry(player.getUuid());
    }
}
