package dev.enderlink.mixin;

import com.llamalad7.mixinextras.injector.ModifyExpressionValue;
import dev.enderlink.client.SteamPlayerNames;
import net.minecraft.client.gui.hud.InGameHud;
import net.minecraft.scoreboard.Scoreboard;
import net.minecraft.scoreboard.ScoreboardEntry;
import net.minecraft.scoreboard.number.NumberFormat;
import net.minecraft.text.Text;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;

@Mixin(InGameHud.class)
abstract class SteamScoreboardMixin {
    @ModifyExpressionValue(method = "method_55439", at = @At(value = "INVOKE",
            target = "Lnet/minecraft/scoreboard/ScoreboardEntry;name()Lnet/minecraft/text/Text;"))
    private Text enderlink$steamScoreboardName(Text original, Scoreboard scoreboard, NumberFormat format,
                                              ScoreboardEntry entry) {
        return SteamPlayerNames.scoreboardLabel(entry.owner(), original);
    }
}
