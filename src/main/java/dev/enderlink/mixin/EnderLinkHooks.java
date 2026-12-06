package dev.enderlink.mixin;

import dev.enderlink.SafeMode;
import org.objectweb.asm.tree.ClassNode;
import org.objectweb.asm.tree.MethodInsnNode;
import org.spongepowered.asm.mixin.extensibility.IMixinConfigPlugin;
import org.spongepowered.asm.mixin.extensibility.IMixinInfo;

import java.util.HashSet;
import java.util.List;
import java.util.Set;

public final class EnderLinkHooks implements IMixinConfigPlugin {
    @Override
    public void postApply(String targetClassName, ClassNode targetClass, String mixinClassName, IMixinInfo info) {
        List<String> required = mixinClassName.endsWith(".ClientPauseMixin")
                ? List.of("keepSharedWorldRunning")
                : List.of("keepEncryption", "authenticateWithSteam", "useSteamProfile",
                        "blockHostProfileShortcut", "requireDistinctPlayerName");
        var calls = new HashSet<String>();
        for (var method : targetClass.methods) {
            for (var instruction : method.instructions) {
                if (instruction instanceof MethodInsnNode call && call.owner.equals(targetClass.name)) calls.add(call.name);
            }
        }
        for (String name : required) {
            if (calls.stream().noneMatch(call -> call.contains("enderlink$" + name))) {
                SafeMode.disable("Another mod or a game update prevented EnderLink's "
                        + (required.size() == 1 ? "pause-menu hook" : "login hook") + " from loading.");
                return;
            }
        }
        if (required.size() > 1) SafeMode.markLoginHookReady();
        else SafeMode.markPauseHookReady();
    }

    @Override public void onLoad(String mixinPackage) {}
    @Override public String getRefMapperConfig() { return null; }
    @Override public boolean shouldApplyMixin(String targetClassName, String mixinClassName) { return true; }
    @Override public void acceptTargets(Set<String> myTargets, Set<String> otherTargets) {}
    @Override public List<String> getMixins() { return null; }
    @Override public void preApply(String targetClassName, ClassNode targetClass, String mixinClassName, IMixinInfo info) {}
}
