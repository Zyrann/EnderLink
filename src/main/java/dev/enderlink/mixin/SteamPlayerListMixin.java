package dev.enderlink.mixin;

import dev.enderlink.client.SteamPlayerNames;
import net.minecraft.client.gui.hud.PlayerListHud;
import net.minecraft.client.network.PlayerListEntry;
import net.minecraft.text.Text;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;

@Mixin(PlayerListHud.class)
abstract class SteamPlayerListMixin {
    @Inject(method = "getPlayerName", at = @At("RETURN"), cancellable = true)
    private void enderlink$steamListName(PlayerListEntry entry, CallbackInfoReturnable<Text> callback) {
        Text original = callback.getReturnValue();
        Text label = SteamPlayerNames.clientLabel(entry.getProfile().getId(), original);
        if (label != original) callback.setReturnValue(label);
    }
}
