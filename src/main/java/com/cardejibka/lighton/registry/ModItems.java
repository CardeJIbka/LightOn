package com.cardejibka.lighton.registry;

import com.cardejibka.lighton.LightOn;
import com.cardejibka.lighton.item.BatteryItem;
import com.cardejibka.lighton.item.FlashlightItem;
import com.cardejibka.lighton.item.LighterItem;
import net.minecraft.core.registries.Registries;
import net.minecraft.world.item.Item;
import net.neoforged.bus.api.IEventBus;
import net.neoforged.neoforge.registries.DeferredHolder;
import net.neoforged.neoforge.registries.DeferredRegister;

public final class ModItems {
    public static final DeferredRegister<Item> ITEMS =
            DeferredRegister.create(Registries.ITEM, LightOn.MODID);

    public static final DeferredHolder<Item, Item> LIGHTER = ITEMS.register("lighter",
            () -> new LighterItem(new Item.Properties().stacksTo(1)));

    public static final DeferredHolder<Item, Item> FLASHLIGHT = ITEMS.register("flashlight",
            () -> new FlashlightItem(new Item.Properties().stacksTo(1)));

    public static final DeferredHolder<Item, Item> BATTERY = ITEMS.register("battery",
            () -> new BatteryItem(new Item.Properties().stacksTo(16)));

    private ModItems() {}

    public static void register(IEventBus eventBus) {
        ITEMS.register(eventBus);
    }
}
