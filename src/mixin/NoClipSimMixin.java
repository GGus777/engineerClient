package com.engineerclient.mixin;

import com.engineerclient.roomeditor.RoomEditor;
import com.llamalad7.mixinextras.injector.ModifyExpressionValue;
import net.minecraft.world.entity.player.Player;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;

// Room Editor, creating: you fly through blocks as a spectator does (noPhysics, never on the ground). RoomEditor.clips is false anywhere but in its own singleplayer world.
@Mixin(Player.class)
public class NoClipSimMixin {
    @ModifyExpressionValue(method = "tick", at = @At(value = "INVOKE", target = "Lnet/minecraft/world/entity/player/Player;isSpectator()Z", ordinal = 0))
    private boolean ec$noPhysics(boolean spectator) {
        return spectator || RoomEditor.clips((Player) (Object) this);
    }

    @ModifyExpressionValue(method = "tick", at = @At(value = "INVOKE", target = "Lnet/minecraft/world/entity/player/Player;isSpectator()Z", ordinal = 1))
    private boolean ec$offGround(boolean spectator) {
        return spectator || RoomEditor.clips((Player) (Object) this);
    }
}
