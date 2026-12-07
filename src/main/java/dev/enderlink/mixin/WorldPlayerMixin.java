package dev.enderlink.mixin;

import com.mojang.authlib.GameProfile;
import dev.enderlink.world.MutablePlayerProfile;
import net.minecraft.entity.player.PlayerEntity;
import org.spongepowered.asm.mixin.Final;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Mutable;
import org.spongepowered.asm.mixin.Shadow;

@Mixin(PlayerEntity.class)
abstract class WorldPlayerMixin implements MutablePlayerProfile {
    @Shadow @Final @Mutable private GameProfile gameProfile;

    @Override
    public void enderlink$setProfile(GameProfile profile) {
        gameProfile = profile;
    }
}
