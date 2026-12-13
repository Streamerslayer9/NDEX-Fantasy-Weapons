package com.example.fantasyweapons;

import net.fabricmc.api.ModInitializer;
import net.fabricmc.fabric.api.itemgroup.v1.ItemGroupEvents;
import net.minecraft.core.Registry;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.core.registries.Registries;
import net.minecraft.resources.Identifier;
import net.minecraft.resources.ResourceKey;
import net.minecraft.world.item.CreativeModeTabs;
import net.minecraft.world.entity.EquipmentSlotGroup;
import net.minecraft.world.entity.ai.attributes.AttributeModifier;
import net.minecraft.world.entity.ai.attributes.Attributes;
import net.minecraft.world.item.Item;
import net.minecraft.world.item.component.ItemAttributeModifiers;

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

    // Melee stats, a little above netherite (netherite sword 8 / axe 10 / mace 6 / trident 9 damage).
    // damage = total damage of one full-strength hit (hearts = damage / 2); speed = swings per second.
    private static final double SWORD_DAMAGE = 9.0, SWORD_SPEED = 1.6;     // netherite sword: 8 / 1.6
    private static final double MACE_DAMAGE = 9.0, MACE_SPEED = 0.8;       // netherite-level mace: 6 / 0.6 (ours has no smash bonus)
    private static final double TRIDENT_DAMAGE = 10.0, TRIDENT_SPEED = 1.1; // vanilla trident: 9 / 1.1
    private static final double AXE_DAMAGE = 11.0, AXE_SPEED = 1.0;        // netherite axe: 10 / 1.0

    private static Item.Properties melee(Item.Properties properties, double damage, double speed) {
        return properties.attributes(ItemAttributeModifiers.builder()
                .add(Attributes.ATTACK_DAMAGE,
                        new AttributeModifier(Item.BASE_ATTACK_DAMAGE_ID, damage - 1.0, AttributeModifier.Operation.ADD_VALUE),
                        EquipmentSlotGroup.MAINHAND)
                .add(Attributes.ATTACK_SPEED,
                        new AttributeModifier(Item.BASE_ATTACK_SPEED_ID, speed - 4.0, AttributeModifier.Operation.ADD_VALUE),
                        EquipmentSlotGroup.MAINHAND)
                .build());
    }

    private static Item weapon(String name) {
        ResourceKey<Item> key = ResourceKey.create(Registries.ITEM, Identifier.fromNamespaceAndPath(MOD_ID, name));
        Item.Properties properties = new Item.Properties().setId(key).stacksTo(1);
        switch (name) {
            case "violet_blade" -> properties = melee(properties, SWORD_DAMAGE, SWORD_SPEED);
            case "spiked_mace" -> properties = melee(properties, MACE_DAMAGE, MACE_SPEED);
            case "golden_trident" -> properties = melee(properties, TRIDENT_DAMAGE, TRIDENT_SPEED);
            case "shadow_battle_axe" -> properties = melee(properties, AXE_DAMAGE, AXE_SPEED);
            default -> {
            }
        }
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
