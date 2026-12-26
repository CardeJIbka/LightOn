package com.cardejibka.lighton.registry;

import com.cardejibka.lighton.LightOn;
import net.minecraft.core.registries.Registries;
import net.minecraft.network.chat.Component;
import net.minecraft.world.item.CreativeModeTab;
import net.minecraft.world.item.ItemStack;
import net.neoforged.bus.api.IEventBus;
import net.neoforged.neoforge.registries.DeferredHolder;
import net.neoforged.neoforge.registries.DeferredRegister;

public final class ModCreativeTabs {
    public static final DeferredRegister<CreativeModeTab> TABS =
            DeferredRegister.create(Registries.CREATIVE_MODE_TAB, LightOn.MODID);

    public static final DeferredHolder<CreativeModeTab, CreativeModeTab> LIGHT_ON_TAB = TABS.register("light_on_tab",
            () -> CreativeModeTab.builder()
                    .title(Component.translatable("itemGroup.lighton"))
                    .icon(() -> new ItemStack(ModItems.LIGHTER.get()))
                    .displayItems((parameters, output) -> {
                        output.accept(ModItems.LIGHTER.get());
                        output.accept(ModItems.FLASHLIGHT.get());
                        output.accept(ModItems.BATTERY.get());
                    })
                    .build());

    private ModCreativeTabs() {}

    public static void register(IEventBus eventBus) {
        TABS.register(eventBus);
    }
}
