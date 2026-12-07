package dev.enderlink.mixin;

import com.mojang.authlib.GameProfile;
import dev.enderlink.world.HostWorld;
import dev.enderlink.world.PermissionPolicy;
import net.minecraft.server.MinecraftServer;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;

@Mixin(MinecraftServer.class)
abstract class WorldServerPermissionMixin {
    @Inject(method = "getPermissionLevel", at = @At("HEAD"), cancellable = true)
    private void enderlink$disableAmbientOperator(GameProfile profile, CallbackInfoReturnable<Integer> callback) {
        if (HostWorld.managed((MinecraftServer) (Object) this)) {
            callback.setReturnValue(PermissionPolicy.level(0, true, false));
        }
    }
}
