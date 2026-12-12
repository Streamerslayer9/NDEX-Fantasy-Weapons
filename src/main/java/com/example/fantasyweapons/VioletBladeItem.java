package com.example.fantasyweapons;

import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.InteractionHand;
import net.minecraft.world.InteractionResult;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.item.Item;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.level.Level;

/** Violet Blade. Right-click to fire "Void Slash" (see {@link VoidSlash}). */
public class VioletBladeItem extends Item {
    /** 12 seconds. */
    public static final int COOLDOWN_TICKS = 12 * 20;

    public VioletBladeItem(Properties properties) {
        super(properties);
    }

    @Override
    public InteractionResult use(Level level, Player player, InteractionHand hand) {
        // The game already blocks use while on cooldown.
        if (!level.isClientSide() && player instanceof ServerPlayer serverPlayer) {
            ItemStack stack = player.getItemInHand(hand);
            VoidSlash.fire(serverPlayer);
            player.getCooldowns().addCooldown(stack, COOLDOWN_TICKS);
        }
        return InteractionResult.SUCCESS; // plays the normal arm swing
    }
}
