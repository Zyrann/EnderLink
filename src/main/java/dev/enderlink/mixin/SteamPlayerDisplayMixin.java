package dev.enderlink.mixin;

import dev.enderlink.client.SteamPlayerNames;
import net.minecraft.entity.player.PlayerEntity;
import net.minecraft.text.Text;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;

@Mixin(PlayerEntity.class)
abstract class SteamPlayerDisplayMixin {
    @Inject(method = "getDisplayName", at = @At("RETURN"), cancellable = true)
    private void enderlink$steamDisplayName(CallbackInfoReturnable<Text> callback) {
        Text original = callback.getReturnValue();
        Text label = SteamPlayerNames.display((PlayerEntity) (Object) this, original);
        if (label != original) callback.setReturnValue(label);
    }
}
