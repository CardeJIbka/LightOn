package com.cardejibka.lighton.client.engine;

import com.cardejibka.lighton.LightOn;
import com.mojang.blaze3d.pipeline.RenderTarget;
import net.minecraft.client.Minecraft;
import net.neoforged.api.distmarker.Dist;
import net.neoforged.bus.api.SubscribeEvent;
import net.neoforged.fml.common.EventBusSubscriber;
import net.neoforged.neoforge.client.event.RenderFrameEvent;
import org.lwjgl.opengl.GL11;
import org.lwjgl.opengl.GL30;

@EventBusSubscriber(modid = LightOn.MODID, value = Dist.CLIENT)
public final class DeepColor {
    static boolean active;
    private static boolean unsupported;

    private DeepColor() {}

    public static boolean isActive() {
        return active;
    }

    @SubscribeEvent
    public static void onFrame(RenderFrameEvent.Pre event) {
        Minecraft mc = Minecraft.getInstance();
        if (mc.level == null) return;
        RenderTarget target = mc.getMainRenderTarget();
        if (target.width <= 0 || target.height <= 0) return;
        boolean want = !unsupported && LightEngine.active() && !LightEngine.shaderPackInUse();
        int oldTexture = GL11.glGetInteger(GL11.GL_TEXTURE_BINDING_2D);
        GL11.glBindTexture(GL11.GL_TEXTURE_2D, target.getColorTextureId());
        int format = GL11.glGetTexLevelParameteri(GL11.GL_TEXTURE_2D, 0, GL11.GL_TEXTURE_INTERNAL_FORMAT);
        if (want && format == GL11.GL_RGBA8) {
            allocate(target, GL11.GL_RGBA16, GL11.GL_UNSIGNED_SHORT);
            format = GL11.GL_RGBA16;
            int oldFramebuffer = GL11.glGetInteger(GL30.GL_DRAW_FRAMEBUFFER_BINDING);
            GL30.glBindFramebuffer(GL30.GL_DRAW_FRAMEBUFFER, target.frameBufferId);
            if (GL30.glCheckFramebufferStatus(GL30.GL_DRAW_FRAMEBUFFER) != GL30.GL_FRAMEBUFFER_COMPLETE) {
                allocate(target, GL11.GL_RGBA8, GL11.GL_UNSIGNED_BYTE);
                format = GL11.GL_RGBA8;
                unsupported = true;
                LightOn.LOGGER.warn("LightOn: 16-bit frame is not supported");
            }
            GL30.glBindFramebuffer(GL30.GL_DRAW_FRAMEBUFFER, oldFramebuffer);
        } else if (!want && format == GL11.GL_RGBA16) {
            allocate(target, GL11.GL_RGBA8, GL11.GL_UNSIGNED_BYTE);
            format = GL11.GL_RGBA8;
        }
        active = format == GL11.GL_RGBA16;
        GL11.glBindTexture(GL11.GL_TEXTURE_2D, oldTexture);
    }

    private static void allocate(RenderTarget target, int format, int type) {
        GL11.glTexImage2D(GL11.GL_TEXTURE_2D, 0, format, target.width, target.height, 0, GL11.GL_RGBA, type, 0L);
    }
}
