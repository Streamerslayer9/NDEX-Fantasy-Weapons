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

import java.util.List;

/**
 * NDEX Fantasy Weapons: five 3D weapons, each with its own right-click ability.
 *
 *   violet_blade       Void Slash         12 s
 *   spiked_mace        Earthbreaker Slam  20 s
 *   golden_trident     Tidal Thrust       18 s
 *   shadow_battle_axe  Crimson Cleave     16 s
 *   vine_bow           Thornshot          15 s
 *
 * The item models are produced by tools/generate_weapons.py.
 */
public class FantasyWeapons implements ModInitializer {
    public static final String MOD_ID = "fantasy_weapons";

    public static final Item VIOLET_BLADE = weapon("violet_blade");
    public static final Item SPIKED_MACE = weapon("spiked_mace");
    public static final Item GOLDEN_TRIDENT = weapon("golden_trident");
    public static final Item SHADOW_BATTLE_AXE = weapon("shadow_battle_axe");
    public static final Item VINE_BOW = weapon("vine_bow");

    private static final List<Item> ALL = List.of(
            VIOLET_BLADE, SPIKED_MACE, GOLDEN_TRIDENT, SHADOW_BATTLE_AXE, VINE_BOW);

    private static Item weapon(String name) {
        ResourceKey<Item> key = ResourceKey.create(Registries.ITEM, Identifier.fromNamespaceAndPath(MOD_ID, name));
        Item.Properties properties = new Item.Properties().setId(key).stacksTo(1);
        Item item = switch (name) {
            case "violet_blade" -> new VioletBladeItem(properties);
            case "spiked_mace" -> new SpikedMaceItem(properties);
            case "golden_trident" -> new GoldenTridentItem(properties);
            case "shadow_battle_axe" -> new BattleAxeItem(properties);
            case "vine_bow" -> new VineBowItem(properties);
            default -> new Item(properties);
        };
        return Registry.register(BuiltInRegistries.ITEM, key, item);
    }

    @Override
    public void onInitialize() {
        MaceSlam.init();
        VoidSlash.init();
        Thornshot.init();
        CrimsonCleave.init();
        TidalThrust.init();

        ItemGroupEvents.modifyEntriesEvent(CreativeModeTabs.COMBAT).register(entries -> {
            for (Item item : ALL) {
                entries.accept(item);
            }
        });
    }
}
