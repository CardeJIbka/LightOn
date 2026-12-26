package com.cardejibka.lighton.mixin;

import com.cardejibka.lighton.client.engine.DarkLift;
import com.cardejibka.lighton.client.engine.DeepColor;
import com.mojang.blaze3d.platform.NativeImage;
import net.minecraft.client.renderer.LightTexture;
import net.minecraft.client.renderer.texture.DynamicTexture;
import org.spongepowered.asm.mixin.Final;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Shadow;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

@Mixin(value = LightTexture.class, priority = 2000)
public class LightTextureMixin {
    @Shadow @Final private NativeImage lightPixels;
    @Shadow @Final private DynamicTexture lightTexture;

    @Inject(method = "updateLightTexture", at = @At("TAIL"))
    private void lighton$readLight(float partialTick, CallbackInfo ci) {
        if (DeepColor.isActive() && DarkLift.keepDetail(this.lightPixels)) {
            this.lightTexture.upload();
        }
        DarkLift.capture(this.lightPixels);
    }
}
