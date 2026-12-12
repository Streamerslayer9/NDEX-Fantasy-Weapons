package com.example.fantasyweapons;

import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.InteractionHand;
import net.minecraft.world.InteractionResult;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.item.Item;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.level.Level;

/** Spiked Mace. Right-click to use "Earthbreaker Slam" (see {@link MaceSlam}). */
public class SpikedMaceItem extends Item {
    /** 20 seconds. */
    public static final int COOLDOWN_TICKS = 20 * 20;

    public SpikedMaceItem(Properties properties) {
        super(properties);
    }

    @Override
    public InteractionResult use(Level level, Player player, InteractionHand hand) {
        // Needs solid ground to launch from. The game already blocks use while on cooldown.
        if (!player.onGround() || player.isPassenger() || player.isInWater()) {
            return InteractionResult.PASS;
        }
        if (!level.isClientSide() && player instanceof ServerPlayer serverPlayer) {
            ItemStack stack = player.getItemInHand(hand);
            if (!MaceSlam.start(serverPlayer)) {
                return InteractionResult.PASS;
            }
            player.getCooldowns().addCooldown(stack, COOLDOWN_TICKS);
        }
        return InteractionResult.SUCCESS;
    }
}
