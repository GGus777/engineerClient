package com.engineerclient.mixin;

import com.engineerclient.roomeditor.RoomPhotos;
import net.minecraft.client.renderer.GameRenderer;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

// Room photos: the frame once the world is drawn, before the hand and the HUD
@Mixin(GameRenderer.class)
public class RoomPhotoMixin {
    @Inject(method = "renderLevel()V", at = @At(value = "INVOKE", target = "Lnet/minecraft/client/renderer/LevelRenderer;render(Lcom/mojang/blaze3d/resource/GraphicsResourceAllocator;ZLnet/minecraft/client/renderer/state/level/CameraRenderState;Lcom/mojang/renderpearl/api/buffers/GpuBufferSlice;Lorg/joml/Vector4f;ZZ)V", shift = At.Shift.AFTER))
    private void ec$roomPhoto(CallbackInfo ci) { RoomPhotos.onWorldDrawn(); }
}
