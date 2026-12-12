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

import java.util.ArrayList;
import java.util.List;

/**
 * Models-only showcase: every weapon is registered in four looks so they can be compared in game.
 *
 *   <weapon>_3d           3D model, no outline
 *   <weapon>_3d_outline   3D model, black outline
 *   <weapon>_2d           flat 2D sprite, no outline
 *   <weapon>_2d_outline   flat 2D sprite, black outline
 *
 * The models/textures are produced by tools/generate_variants.py.
 */
public class FantasyWeapons implements ModInitializer {
    public static final String MOD_ID = "fantasy_weapons";

    private static final String[] WEAPONS = {
            "violet_blade", "spiked_mace", "golden_trident",
            "silver_battle_axe", "shadow_battle_axe", "vine_bow"
    };
    private static final String[] VARIANTS = {"3d", "3d_outline", "2d", "2d_outline"};

    /** All 24 items, grouped weapon by weapon in the order 3D, 3D outline, 2D, 2D outline. */
    public static final List<Item> ITEMS = registerAll();

    private static List<Item> registerAll() {
        List<Item> items = new ArrayList<>();
        for (String weapon : WEAPONS) {
            for (String variant : VARIANTS) {
                items.add(weapon(weapon + "_" + variant, weapon));
            }
        }
        return items;
    }

    private static Item weapon(String name, String base) {
        ResourceKey<Item> key = ResourceKey.create(Registries.ITEM, Identifier.fromNamespaceAndPath(MOD_ID, name));
        Item.Properties properties = new Item.Properties().setId(key).stacksTo(1);
        Item item;
        if (base.equals("spiked_mace")) {
            item = new SpikedMaceItem(properties);
        } else if (base.equals("violet_blade")) {
            item = new VioletBladeItem(properties);
        } else if (base.equals("silver_battle_axe") || base.equals("shadow_battle_axe")) {
            item = new BattleAxeItem(properties);
        } else if (base.equals("golden_trident")) {
            item = new GoldenTridentItem(properties);
        } else if (base.equals("vine_bow")) {
            item = new VineBowItem(properties);
        } else {
            item = new Item(properties);
        }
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
            for (Item item : ITEMS) {
                entries.accept(item);
            }
        });
    }
}
