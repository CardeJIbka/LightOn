package com.cardejibka.lighton.item;

import com.cardejibka.lighton.client.LighterClient;
import net.minecraft.core.component.DataComponents;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.sounds.SoundEvents;
import net.minecraft.sounds.SoundSource;
import net.minecraft.util.Mth;
import net.minecraft.world.InteractionHand;
import net.minecraft.world.InteractionResultHolder;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.item.Item;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.component.CustomData;
import net.minecraft.world.level.Level;

public class LighterItem extends Item {
    public static final int MAX_CHARGE = 20 * 150;

    public static final float BLOW_OUT_DELTA = 66.0F;

    private static final float CHANCE_EMPTY = 0.10F;
    private static final float CHANCE_FULL = 0.80F;

    private static final int COOLDOWN_TICKS = 10;
    private static final String LAST_USE = "lo_lighter_last";
    private static final String KEY_CHARGE = "lo_lighter_charge";
    private static final String KEY_LIT = "lo_lighter_lit";
    private static final String KEY_YAW = "lo_lighter_yaw";
    private static final String KEY_PITCH = "lo_lighter_pitch";

    public LighterItem(Properties properties) {
        super(properties);
    }

    private static CompoundTag tag(ItemStack stack) {
        CustomData data = stack.get(DataComponents.CUSTOM_DATA);
        return data == null ? new CompoundTag() : data.copyTag();
    }

    public static int getCharge(ItemStack stack) {
        CompoundTag t = tag(stack);
        return t.contains(KEY_CHARGE) ? Mth.clamp(t.getInt(KEY_CHARGE), 0, MAX_CHARGE) : MAX_CHARGE;
    }

    public static float chargeFraction(ItemStack stack) {
        return getCharge(stack) / (float) MAX_CHARGE;
    }

    public static boolean isLit(ItemStack stack) {
        return tag(stack).getBoolean(KEY_LIT);
    }

    public static void refill(ItemStack stack, int amount) {
        int charge = Mth.clamp(getCharge(stack) + amount, 0, MAX_CHARGE);
        CustomData.update(DataComponents.CUSTOM_DATA, stack, t -> t.putInt(KEY_CHARGE, charge));
    }

    public static float igniteChance(ItemStack stack) {
        int charge = getCharge(stack);
        if (charge <= 0) {
            return 0.0F;
        }
        return Mth.lerp(charge / (float) MAX_CHARGE, CHANCE_EMPTY, CHANCE_FULL);
    }

    private static void setLit(ItemStack stack, boolean lit) {
        CustomData.update(DataComponents.CUSTOM_DATA, stack, t -> {
            t.putBoolean(KEY_LIT, lit);
            t.remove(KEY_YAW);
            t.remove(KEY_PITCH);
        });
    }

    private static void extinguish(Level level, Player player, ItemStack stack, boolean blown) {
        setLit(stack, false);
        level.playSound(null, player.blockPosition(), SoundEvents.FIRE_EXTINGUISH, SoundSource.PLAYERS,
                blown ? 0.12F : 0.08F, blown ? 1.9F : 2.2F);
    }

    @Override
    public InteractionResultHolder<ItemStack> use(Level level, Player player, InteractionHand hand) {
        ItemStack stack = player.getItemInHand(hand);

        CompoundTag data = player.getPersistentData();
        long now = level.getGameTime();
        long last = data.contains(LAST_USE) ? data.getLong(LAST_USE) : Long.MIN_VALUE / 2;
        if (now - last < COOLDOWN_TICKS) {
            return InteractionResultHolder.fail(stack);
        }
        data.putLong(LAST_USE, now);

        if (level.isClientSide) {
            LighterClient.onUse(player, stack);
        } else {
            useOnServer(level, player, stack);
        }

        return InteractionResultHolder.fail(stack);
    }

    private static void useOnServer(Level level, Player player, ItemStack stack) {
        if (isLit(stack)) {
            if (player.isShiftKeyDown()) {
                extinguish(level, player, stack, false);
            }
            return;
        }
        if (player.isShiftKeyDown()) {
            return;
        }

        level.playSound(null, player.blockPosition(), SoundEvents.FLINTANDSTEEL_USE, SoundSource.PLAYERS,
                0.55F, 1.0F + player.getRandom().nextFloat() * 0.12F);

        if (player.isSprinting()) {
            return;
        }
        if (player.getRandom().nextFloat() < igniteChance(stack)) {
            setLit(stack, true);
        }
    }

    @Override
    public void inventoryTick(ItemStack stack, Level level, Entity entity, int slotId, boolean isSelected) {
        super.inventoryTick(stack, level, entity, slotId, isSelected);
        if (level.isClientSide || !(entity instanceof Player player)) {
            return;
        }
        CompoundTag data = tag(stack);
        if (!data.getBoolean(KEY_LIT)) {
            return;
        }

        if (player.getMainHandItem() != stack && player.getOffhandItem() != stack) {
            setLit(stack, false);
            return;
        }

        float yaw = player.getYRot();
        float pitch = player.getXRot();
        float moved = data.contains(KEY_YAW)
                ? Math.abs(Mth.wrapDegrees(yaw - data.getFloat(KEY_YAW))) + Math.abs(pitch - data.getFloat(KEY_PITCH))
                : 0.0F;
        if (player.isSprinting() || moved > BLOW_OUT_DELTA) {
            extinguish(level, player, stack, true);
            return;
        }

        int charge = (data.contains(KEY_CHARGE) ? data.getInt(KEY_CHARGE) : MAX_CHARGE) - 1;
        if (charge <= 0) {
            CustomData.update(DataComponents.CUSTOM_DATA, stack, t -> t.putInt(KEY_CHARGE, 0));
            extinguish(level, player, stack, false);
            return;
        }
        CustomData.update(DataComponents.CUSTOM_DATA, stack, t -> {
            t.putInt(KEY_CHARGE, charge);
            t.putFloat(KEY_YAW, yaw);
            t.putFloat(KEY_PITCH, pitch);
        });
    }

    @Override
    public boolean isBarVisible(ItemStack stack) {
        return getCharge(stack) < MAX_CHARGE;
    }

    @Override
    public int getBarWidth(ItemStack stack) {
        return Math.round(13.0F * chargeFraction(stack));
    }

    @Override
    public int getBarColor(ItemStack stack) {
        return Mth.hsvToRgb(0.02F + 0.10F * chargeFraction(stack), 0.9F, 1.0F);
    }

    public boolean shouldCauseReequipAnimation(ItemStack oldStack, ItemStack newStack, boolean slotChanged) {
        return slotChanged || oldStack.getItem() != newStack.getItem();
    }

    public boolean allowComponentsUpdateAnimation(Player player, InteractionHand hand, ItemStack oldStack, ItemStack newStack) {
        return false;
    }
}