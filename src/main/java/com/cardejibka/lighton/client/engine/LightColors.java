package com.cardejibka.lighton.client.engine;

import com.cardejibka.lighton.item.FlashlightItem;
import com.cardejibka.lighton.item.LighterItem;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.world.item.BlockItem;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.minecraft.world.level.block.Block;

public final class LightColors {
    public record Glow(float r, float g, float b, float range, float power, float flicker) {
    }

    static final Glow FIRE = new Glow(1.00F, 0.52F, 0.18F, 9.0F, 1.3F, 0.20F);

    private LightColors() {
    }

    public static Glow of(ItemStack stack) {
        if (stack.isEmpty() || stack.getItem() instanceof LighterItem || stack.getItem() instanceof FlashlightItem) {
            return null;
        }
        if (stack.is(Items.LAVA_BUCKET)) {
            return new Glow(1.00F, 0.42F, 0.10F, 11.0F, 1.3F, 0.08F);
        }
        if (stack.getItem() instanceof BlockItem item) {
            int light = item.getBlock().defaultBlockState().getLightEmission();
            if (light >= StaticLights.MIN_EMISSION) {
                return of(item.getBlock(), light);
            }
        }
        return null;
    }

    static Glow of(Block block, int light) {
        String id = BuiltInRegistries.BLOCK.getKey(block).getPath();
        float range = 2.0F + light * 0.72F;
        float power = 1.6F * light / 14.0F;
        float r = 1.00F, g = 0.62F, b = 0.30F, flicker = 0.0F;
        if (id.contains("soul")) {
            r = 0.28F; g = 0.72F; b = 0.95F; flicker = 0.10F;
        } else if (id.contains("redstone_torch") || id.contains("redstone_wall_torch") || id.contains("redstone_ore")) {
            r = 1.00F; g = 0.16F; b = 0.07F;
        } else if (id.contains("sea_lantern") || id.contains("beacon") || id.contains("conduit") || id.contains("sea_pickle")) {
            r = 0.62F; g = 0.86F; b = 0.95F;
        } else if (id.contains("end_rod")) {
            r = 0.95F; g = 0.90F; b = 0.95F;
        } else if (id.contains("portal") || id.contains("crying") || id.contains("respawn") || id.contains("ender")) {
            r = 0.62F; g = 0.28F; b = 0.95F;
        } else if (id.contains("verdant")) {
            r = 0.55F; g = 1.00F; b = 0.60F;
        } else if (id.contains("pearlescent")) {
            r = 0.95F; g = 0.62F; b = 0.95F;
        } else if (id.contains("glow_lichen") || id.contains("sculk")) {
            r = 0.40F; g = 0.85F; b = 0.70F; power *= 0.7F;
        } else if (id.contains("glowstone") || id.contains("lamp") || id.contains("shroomlight") || id.contains("froglight")) {
            r = 1.00F; g = 0.78F; b = 0.46F;
        } else if (id.contains("lava")) {
            r = 1.00F; g = 0.42F; b = 0.10F; flicker = 0.06F;
        } else if (id.contains("fire") || id.contains("campfire")) {
            g = 0.50F; b = 0.17F; flicker = 0.18F;
        } else if (id.contains("lantern")) {
            flicker = 0.04F;
        } else if (id.contains("torch") || id.contains("candle")) {
            flicker = 0.10F;
        }
        return new Glow(r, g, b, range, power, flicker);
    }
}
