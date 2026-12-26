package com.cardejibka.lighton.client;

import com.cardejibka.lighton.LightOn;
import com.cardejibka.lighton.item.FlashlightItem;
import com.cardejibka.lighton.network.FocusPayload;
import net.minecraft.client.Minecraft;
import net.minecraft.sounds.SoundEvents;
import net.minecraft.world.entity.player.Player;
import net.neoforged.api.distmarker.Dist;
import net.neoforged.bus.api.SubscribeEvent;
import net.neoforged.fml.common.EventBusSubscriber;
import net.neoforged.neoforge.client.event.InputEvent;
import net.neoforged.neoforge.network.PacketDistributor;

@EventBusSubscriber(modid = LightOn.MODID, value = Dist.CLIENT)
public final class FocusScroll {
    private FocusScroll() {
    }

    @SubscribeEvent
    public static void onScroll(InputEvent.MouseScrollingEvent event) {
        Minecraft mc = Minecraft.getInstance();
        Player player = mc.player;
        if (player == null || mc.screen != null || player.isSpectator() || !mc.options.keyShift.isDown()
                || event.getScrollDeltaY() == 0.0D) {
            return;
        }
        if (!(player.getMainHandItem().getItem() instanceof FlashlightItem)
                && !(player.getOffhandItem().getItem() instanceof FlashlightItem)) {
            return;
        }
        PacketDistributor.sendToServer(new FocusPayload(event.getScrollDeltaY() > 0 ? -1 : 1));
        player.playSound(SoundEvents.UI_BUTTON_CLICK.value(), 0.15F, 1.9F);
        event.setCanceled(true);
    }
}
