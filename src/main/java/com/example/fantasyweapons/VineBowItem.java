package com.example.fantasyweapons;

import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.InteractionHand;
import net.minecraft.world.InteractionResult;
import net.minecraft.world.entity.LivingEntity;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.item.Item;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.ItemUseAnimation;
import net.minecraft.world.level.Level;

/**
 * Vine Bow. Hold right-click: the bow draws for 1 second while green energy gathers, then it
 * fires one energy arrow by itself (no arrows needed). See {@link Thornshot}.
 */
public class VineBowItem extends Item {
    /** 15 seconds. */
    public static final int COOLDOWN_TICKS = 15 * 20;
    /** 1 second of drawing before the arrow is released. */
    public static final int CHARGE_TICKS = 20;
    private static final int MAX_USE_TICKS = 72000;

    public VineBowItem(Properties properties) {
        super(properties);
    }

    @Override
    public InteractionResult use(Level level, Player player, InteractionHand hand) {
        // The game already blocks use while on cooldown.
        player.startUsingItem(hand);
        return InteractionResult.CONSUME;
    }

    @Override
    public int getUseDuration(ItemStack stack, LivingEntity entity) {
        return MAX_USE_TICKS;
    }

    /** Makes the player hold and draw it like a bow. */
    @Override
    public ItemUseAnimation getUseAnimation(ItemStack stack) {
        return ItemUseAnimation.BOW;
    }

    @Override
    public void onUseTick(Level level, LivingEntity entity, ItemStack stack, int remainingUseDuration) {
        if (level.isClientSide() || !(entity instanceof ServerPlayer player)) {
            return;
        }
        int charged = MAX_USE_TICKS - remainingUseDuration;
        Thornshot.charge(player, charged);
        if (charged >= CHARGE_TICKS) {
            Thornshot.fire(player);
            player.getCooldowns().addCooldown(stack, COOLDOWN_TICKS);
            player.stopUsingItem();
        }
    }
}
