package com.cardejibka.lighton.client;

import com.cardejibka.lighton.LightOn;
import com.cardejibka.lighton.client.light.DynamicLight;
import com.cardejibka.lighton.client.particle.ArcParticle;
import com.cardejibka.lighton.client.particle.LighterFlameParticle;
import com.cardejibka.lighton.item.LighterItem;
import com.cardejibka.lighton.registry.ModParticles;
import net.minecraft.client.Camera;
import net.minecraft.client.Minecraft;
import net.minecraft.client.multiplayer.ClientLevel;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.util.Mth;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.LightBlock;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.phys.Vec3;
import net.neoforged.api.distmarker.Dist;
import net.neoforged.bus.api.SubscribeEvent;
import net.neoforged.fml.common.EventBusSubscriber;
import net.neoforged.neoforge.client.event.ClientPlayerNetworkEvent;
import net.neoforged.neoforge.client.event.ClientTickEvent;
import net.neoforged.neoforge.client.event.RenderGuiLayerEvent;
import net.neoforged.neoforge.client.gui.VanillaGuiLayers;

@EventBusSubscriber(modid = LightOn.MODID, value = Dist.CLIENT)
public final class LighterClient {
    private static final float FLAME_MIN = 0.30F;

    private static final int LIGHT_MAX = 6;

    private static Vec3 lightAnchor;
    private static int lightLevel;

    private LighterClient() {
    }

    public static boolean holdingLighter(Player player) {
        return player.getMainHandItem().getItem() instanceof LighterItem
                || player.getOffhandItem().getItem() instanceof LighterItem;
    }

    public static ItemStack heldLighter(Player player) {
        ItemStack main = player.getMainHandItem();
        if (main.getItem() instanceof LighterItem) {
            return main;
        }
        ItemStack off = player.getOffhandItem();
        return off.getItem() instanceof LighterItem ? off : ItemStack.EMPTY;
    }

    public static boolean isLit(Player player) {
        ItemStack stack = heldLighter(player);
        return !stack.isEmpty() && LighterItem.isLit(stack);
    }

    public static float flameScale(Player player) {
        ItemStack stack = heldLighter(player);
        if (stack.isEmpty()) {
            return FLAME_MIN;
        }
        float f = LighterItem.chargeFraction(stack);
        return FLAME_MIN + (1.0F - FLAME_MIN) * (float) Math.pow(f, 0.7D);
    }

    public static void onUse(Player player, ItemStack stack) {
        if (player.isShiftKeyDown() || LighterItem.isLit(stack)) {
            return;
        }
        spawnSparks(player);
    }

    @SubscribeEvent
    public static void onGuiLayer(RenderGuiLayerEvent.Pre event) {
        if (VanillaGuiLayers.CROSSHAIR.equals(event.getName()) && !Minecraft.getInstance().options.hideGui) {
            float pt = event.getPartialTick().getGameTimeDeltaPartialTick(false);
            ArcParticle.renderOverlay(event.getGuiGraphics(), pt);
            LighterFlameParticle.renderOverlay(event.getGuiGraphics(), pt);
        }
    }

    @SubscribeEvent
    public static void onLogout(ClientPlayerNetworkEvent.LoggingOut event) {
        DynamicLight.clear();
        lightAnchor = null;
    }

    @SubscribeEvent
    public static void onClientTick(ClientTickEvent.Post event) {
        Player player = Minecraft.getInstance().player;
        if (player == null) {
            DynamicLight.clear();
            lightAnchor = null;
            return;
        }
        boolean lighterLit = isLit(player);
        if (lighterLit) {
            ensureFlame(player);
        }
        updateLight(player, lighterLit);
    }

    private static boolean isPlainAir(BlockState state) {
        return state.isAir() && !state.is(Blocks.LIGHT);
    }

    private static void updateLight(Player player, boolean on) {
        ClientLevel level = Minecraft.getInstance().level;
        if (level == null) {
            DynamicLight.clear();
            lightAnchor = null;
            return;
        }
        if (!on || com.cardejibka.lighton.client.engine.LightEngine.active()) {
            if (lightAnchor != null) {
                DynamicLight.clear("flame", level);
                lightAnchor = null;
            }
            return;
        }

        int value = Mth.clamp(Math.round(LIGHT_MAX * flameScale(player)), 1, LIGHT_MAX);
        Vec3 anchor = player.getEyePosition().add(player.getViewVector(1.0F).scale(0.45D));

        if (lightAnchor != null && lightLevel == value
                && lightAnchor.distanceToSqr(anchor) < 1.2D * 1.2D) {
            return;
        }

        DynamicLight.apply("flame", level, buildLighterCloud(level, anchor, value));
        lightAnchor = anchor;
        lightLevel = value;
    }

    private static java.util.Map<BlockPos, Integer> buildLighterCloud(ClientLevel level, Vec3 anchor, int value) {
        java.util.Map<BlockPos, Integer> cells = new java.util.LinkedHashMap<>();
        BlockPos center = BlockPos.containing(anchor);
        cells.put(center, value);

        int halo = Math.max(1, value - 2);
        for (Direction direction : Direction.Plane.HORIZONTAL) {
            BlockPos pos = center.relative(direction);
            BlockState state = level.getBlockState(pos);
            if (state.isAir() || state.is(Blocks.LIGHT)) {
                cells.put(pos, halo);
            }
        }
        return cells;
    }

    private static void ensureFlame(Player player) {
        if (LighterFlameParticle.aliveNow()) {
            return;
        }
        Vec3 tip = LighterAnchor.position();
        player.level().addParticle(ModParticles.LIGHTER_FLAME.get(), tip.x, tip.y, tip.z, 0.0D, 0.0D, 0.0D);
    }

    private static void spawnSparks(Player player) {
        Level level = player.level();
        Camera camera = Minecraft.getInstance().gameRenderer.getMainCamera();
        Vec3 tip = LighterAnchor.position(camera, 1.0F);
        Vec3 look = new Vec3(camera.getLookVector());
        Vec3 right = new Vec3(camera.getLeftVector()).scale(-1.0D);
        Vec3 up = new Vec3(camera.getUpVector());
        var random = player.getRandom();

        int count = 9 + random.nextInt(6);
        double scale = LighterAnchor.sizeScale() * ArcParticle.SIZE_BOOST;
        for (int i = 0; i < count; i++) {
            double speed = (0.010D + random.nextDouble() * 0.022D) * scale;
            Vec3 dir = up.scale(0.35D + random.nextDouble() * 0.90D)
                    .add(look.scale((random.nextDouble() - 0.2D) * 0.70D))
                    .add(right.scale((random.nextDouble() - 0.5D) * 1.50D))
                    .normalize()
                    .scale(speed);
            Vec3 start = tip
                    .add(right.scale((random.nextDouble() - 0.5D) * 0.008D * scale))
                    .add(up.scale((random.nextDouble() - 0.5D) * 0.004D * scale));
            level.addParticle(ModParticles.ELECTRIC_ARC.get(), start.x, start.y, start.z, dir.x, dir.y, dir.z);
        }
    }
}
