package com.example.fantasyweapons;

import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.InteractionHand;
import net.minecraft.world.InteractionResult;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.item.Item;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.level.Level;

/** Golden Trident. Right-click to use "Tidal Thrust" (see {@link TidalThrust}). */
public class GoldenTridentItem extends Item {
    /** 18 seconds. */
    public static final int COOLDOWN_TICKS = 18 * 20;

    public GoldenTridentItem(Properties properties) {
        super(properties);
    }

    @Override
    public InteractionResult use(Level level, Player player, InteractionHand hand) {
        // The game already blocks use while on cooldown.
        if (!level.isClientSide() && player instanceof ServerPlayer serverPlayer) {
            ItemStack stack = player.getItemInHand(hand);
            if (!TidalThrust.start(serverPlayer)) {
                return InteractionResult.PASS;
            }
            player.getCooldowns().addCooldown(stack, COOLDOWN_TICKS);
        }
        return InteractionResult.SUCCESS;
    }
}
