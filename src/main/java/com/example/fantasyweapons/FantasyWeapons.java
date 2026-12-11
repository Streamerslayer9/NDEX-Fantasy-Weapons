package com.example.fantasyweapons;

import net.fabricmc.api.ModInitializer;
import net.fabricmc.fabric.api.itemgroup.v1.ItemGroupEvents;
import net.minecraft.core.Registry;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.core.registries.Registries;
import net.minecraft.resources.Identifier;
import net.minecraft.resources.ResourceKey;
import net.minecraft.world.item.CreativeModeTabs;
import net.minecraft.world.item.Item;

/** Models-only first pass: six plain items so the models can be seen in game. */
public class FantasyWeapons implements ModInitializer {
    public static final String MOD_ID = "fantasy_weapons";

    public static final Item SILVER_BATTLE_AXE = weapon("silver_battle_axe");
    public static final Item SHADOW_BATTLE_AXE = weapon("shadow_battle_axe");
    public static final Item VINE_BOW = weapon("vine_bow");
    public static final Item VIOLET_BLADE = weapon("violet_blade");
    public static final Item SPIKED_MACE = weapon("spiked_mace");
    public static final Item GOLDEN_TRIDENT = weapon("golden_trident");

    private static Item weapon(String name) {
        ResourceKey<Item> key = ResourceKey.create(Registries.ITEM, Identifier.fromNamespaceAndPath(MOD_ID, name));
        return Registry.register(BuiltInRegistries.ITEM, key, new Item(new Item.Properties().setId(key).stacksTo(1)));
    }

    @Override
    public void onInitialize() {
        ItemGroupEvents.modifyEntriesEvent(CreativeModeTabs.COMBAT).register(entries -> {
            entries.accept(VIOLET_BLADE);
            entries.accept(SPIKED_MACE);
            entries.accept(GOLDEN_TRIDENT);
            entries.accept(SILVER_BATTLE_AXE);
            entries.accept(SHADOW_BATTLE_AXE);
            entries.accept(VINE_BOW);
        });
    }
}
