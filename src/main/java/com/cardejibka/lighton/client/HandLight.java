package com.cardejibka.lighton.client;

import com.cardejibka.lighton.client.engine.LightColors;
import com.cardejibka.lighton.LightConfig;
import com.cardejibka.lighton.item.LighterItem;
import net.minecraft.client.Minecraft;
import net.minecraft.client.renderer.LightTexture;
import net.minecraft.world.InteractionHand;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.item.ItemStack;

public final class HandLight {
    private HandLight() {
    }

    public static int boost(int packedLight) {
        Player player = Minecraft.getInstance().player;
        if (player == null) {
            return packedLight;
        }
        int level = 0;
        for (InteractionHand hand : InteractionHand.values()) {
            ItemStack stack = player.getItemInHand(hand);
            if (stack.getItem() instanceof LighterItem && LighterItem.isLit(stack)) {
                level = 13;
            }
            if (LightConfig.vanillaLights() && LightColors.of(stack) != null) {
                level = 13;
            }
        }
        if (FlashlightClient.isHoldingOn(player)) {
            level = Math.max(level, 7);
        }
        return LightTexture.pack(Math.max(level, LightTexture.block(packedLight)), LightTexture.sky(packedLight));
    }
}
