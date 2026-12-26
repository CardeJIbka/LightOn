package com.cardejibka.lighton.item;

import com.cardejibka.lighton.registry.ModItems;
import com.cardejibka.lighton.registry.ModSounds;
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

public class FlashlightItem extends Item {
    public static final int MAX_CHARGE = 20 * 900;

    private static final int DRAIN_STEP = 10;

    private static final int COOLDOWN_TICKS = 6;
    private static final String LAST_USE = "lo_flashlight_last";
    private static final String KEY_CHARGE = "lo_flashlight_charge";
    private static final String KEY_ON = "lo_flashlight_on";

    private static final String KEY_FOCUS = "lo_flashlight_focus";
    public static final int FOCUS_STEPS = 4;

    public static int getFocus(ItemStack stack) {
        return Mth.clamp(tag(stack).getInt(KEY_FOCUS), -FOCUS_STEPS, FOCUS_STEPS);
    }

    public static void setFocus(ItemStack stack, int focus) {
        CustomData.update(DataComponents.CUSTOM_DATA, stack,
                t -> t.putInt(KEY_FOCUS, Mth.clamp(focus, -FOCUS_STEPS, FOCUS_STEPS)));
    }

    public static float zoomOf(ItemStack stack) {
        return (float) Math.pow(2.0D, getFocus(stack) / 5.0D);
    }

    public FlashlightItem(Properties properties) {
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

    public static boolean isOn(ItemStack stack) {
        return tag(stack).getBoolean(KEY_ON);
    }

    public static void recharge(ItemStack stack, int amount) {
        int charge = Mth.clamp(getCharge(stack) + amount, 0, MAX_CHARGE);
        CustomData.update(DataComponents.CUSTOM_DATA, stack, t -> t.putInt(KEY_CHARGE, charge));
    }

    private static void setOn(ItemStack stack, boolean on) {
        CustomData.update(DataComponents.CUSTOM_DATA, stack, t -> t.putBoolean(KEY_ON, on));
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

        ItemStack other = player.getItemInHand(hand == InteractionHand.MAIN_HAND
                ? InteractionHand.OFF_HAND : InteractionHand.MAIN_HAND);
        if (player.isShiftKeyDown() && other.is(ModItems.BATTERY.get())) {
            if (!level.isClientSide && getCharge(stack) < MAX_CHARGE) {
                recharge(stack, MAX_CHARGE);
                if (!player.getAbilities().instabuild) {
                    other.shrink(1);
                }
                level.playSound(null, player.blockPosition(), SoundEvents.UI_BUTTON_CLICK.value(),
                        SoundSource.PLAYERS, 0.6F, 1.9F);
            }
            return InteractionResultHolder.fail(stack);
        }

        if (!level.isClientSide) {
            boolean currentlyOn = isOn(stack);
            if (currentlyOn) {
                setOn(stack, false);
                level.playSound(null, player.blockPosition(), ModSounds.FLASHLIGHT_OFF.get(),
                        SoundSource.PLAYERS, 0.8F, 1.0F);
            } else if (getCharge(stack) > 0) {
                setOn(stack, true);
                level.playSound(null, player.blockPosition(), ModSounds.FLASHLIGHT_ON.get(),
                        SoundSource.PLAYERS, 0.8F, 1.0F);
            } else {
                level.playSound(null, player.blockPosition(), ModSounds.FLASHLIGHT_OFF.get(),
                        SoundSource.PLAYERS, 0.5F, 0.8F);
            }
        }

        return InteractionResultHolder.fail(stack);
    }

    @Override
    public void inventoryTick(ItemStack stack, Level level, Entity entity, int slotId, boolean isSelected) {
        super.inventoryTick(stack, level, entity, slotId, isSelected);
        if (level.isClientSide || !isOn(stack)) {
            return;
        }

        if (!(entity instanceof Player player)
                || (player.getMainHandItem() != stack && player.getOffhandItem() != stack)) {
            setOn(stack, false);
            return;
        }

        if (level.getGameTime() % DRAIN_STEP != 0) {
            return;
        }
        int charge = getCharge(stack) - DRAIN_STEP;
        if (charge <= 0) {
            CustomData.update(DataComponents.CUSTOM_DATA, stack, t -> {
                t.putInt(KEY_CHARGE, 0);
                t.putBoolean(KEY_ON, false);
            });
            level.playSound(null, player.blockPosition(), ModSounds.FLASHLIGHT_OFF.get(),
                    SoundSource.PLAYERS, 0.8F, 0.9F);
            return;
        }

        CustomData.update(DataComponents.CUSTOM_DATA, stack, t -> t.putInt(KEY_CHARGE, charge));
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
        return Mth.hsvToRgb(0.55F * chargeFraction(stack), 0.75F, 1.0F);
    }

    public boolean shouldCauseReequipAnimation(ItemStack oldStack, ItemStack newStack, boolean slotChanged) {
        return slotChanged || oldStack.getItem() != newStack.getItem();
    }

    public boolean allowComponentsUpdateAnimation(Player player, InteractionHand hand, ItemStack oldStack, ItemStack newStack) {
        return false;
    }
}