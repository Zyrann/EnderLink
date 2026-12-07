package dev.enderlink.mixin;

import dev.enderlink.world.HostWorld;
import dev.enderlink.world.PermissionPolicy;
import net.minecraft.entity.Entity;
import net.minecraft.server.command.ServerCommandSource;
import net.minecraft.server.network.ServerPlayerEntity;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;

@Mixin(Entity.class)
abstract class WorldPermissionMixin {
    @Inject(method = "getCommandSource", at = @At("RETURN"), cancellable = true)
    private void enderlink$applyWorldPermission(CallbackInfoReturnable<ServerCommandSource> callback) {
        if (!((Object) this instanceof ServerPlayerEntity player)) return;
        var server = player.getServer();
        if (server == null || !HostWorld.managed(server)) return;
        var world = HostWorld.get(server);
        int level = PermissionPolicy.level(0, true, world != null && world.hasGrant(player.getUuid()));
        callback.setReturnValue(callback.getReturnValue().withLevel(level));
    }
}
