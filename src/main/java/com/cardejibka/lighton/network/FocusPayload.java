package com.cardejibka.lighton.network;

import com.cardejibka.lighton.LightOn;
import com.cardejibka.lighton.item.FlashlightItem;
import io.netty.buffer.ByteBuf;
import net.minecraft.network.codec.ByteBufCodecs;
import net.minecraft.network.codec.StreamCodec;
import net.minecraft.network.protocol.common.custom.CustomPacketPayload;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.world.InteractionHand;
import net.minecraft.world.item.ItemStack;
import net.neoforged.bus.api.SubscribeEvent;
import net.neoforged.fml.common.EventBusSubscriber;
import net.neoforged.neoforge.network.event.RegisterPayloadHandlersEvent;

public record FocusPayload(int step) implements CustomPacketPayload {
    public static final Type<FocusPayload> TYPE =
            new Type<>(ResourceLocation.fromNamespaceAndPath(LightOn.MODID, "focus"));
    public static final StreamCodec<ByteBuf, FocusPayload> CODEC =
            ByteBufCodecs.VAR_INT.map(FocusPayload::new, FocusPayload::step);

    @Override
    public Type<FocusPayload> type() {
        return TYPE;
    }

    @EventBusSubscriber(modid = LightOn.MODID, bus = EventBusSubscriber.Bus.MOD)
    public static final class Register {
        @SubscribeEvent
        public static void onRegister(RegisterPayloadHandlersEvent event) {
            event.registrar("1").playToServer(TYPE, CODEC, (payload, context) -> {
                for (InteractionHand hand : InteractionHand.values()) {
                    ItemStack stack = context.player().getItemInHand(hand);
                    if (stack.getItem() instanceof FlashlightItem) {
                        FlashlightItem.setFocus(stack,
                                FlashlightItem.getFocus(stack) + Integer.signum(payload.step()));
                        return;
                    }
                }
            });
        }
    }
}
