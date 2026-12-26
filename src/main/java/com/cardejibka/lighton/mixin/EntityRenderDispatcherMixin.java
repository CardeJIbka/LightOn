package com.cardejibka.lighton.mixin;

import com.cardejibka.lighton.client.engine.MobShadows;
import com.mojang.blaze3d.vertex.PoseStack;
import net.minecraft.client.renderer.MultiBufferSource;
import net.minecraft.client.renderer.entity.EntityRenderDispatcher;
import net.minecraft.world.entity.Entity;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.ModifyVariable;

@Mixin(EntityRenderDispatcher.class)
public class EntityRenderDispatcherMixin {
    // Здесь уже выбран объект, но его рендерер ещё не запрошен. Это работает
    // и для мобов, у которых нет стандартного LivingEntityRenderer.
    @ModifyVariable(method = "render(Lnet/minecraft/world/entity/Entity;DDDFFLcom/mojang/blaze3d/vertex/PoseStack;Lnet/minecraft/client/renderer/MultiBufferSource;I)V",
            at = @At("HEAD"), argsOnly = true, ordinal = 0, require = 0)
    private MultiBufferSource lighton$record(MultiBufferSource original, Entity entity, double x, double y,
                                             double z, float yaw, float pt, PoseStack pose,
                                             MultiBufferSource buffers, int packedLight) {
        return MobShadows.record(entity, original);
    }
}
