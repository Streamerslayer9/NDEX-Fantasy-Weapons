package com.example.fantasyweapons;

import net.fabricmc.fabric.api.event.lifecycle.v1.ServerTickEvents;
import net.minecraft.core.BlockPos;
import net.minecraft.core.particles.ParticleTypes;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.sounds.SoundEvents;
import net.minecraft.sounds.SoundSource;
import net.minecraft.world.damagesource.DamageSource;
import net.minecraft.world.entity.LivingEntity;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.phys.AABB;
import net.minecraft.world.phys.Vec3;

import java.util.ArrayList;
import java.util.Iterator;
import java.util.List;
import java.util.UUID;
import java.util.concurrent.ThreadLocalRandom;

/**
 * "Thornshot": green energy gathers while the bow draws, then the bow fires one green energy
 * arrow (no ammo) that leaves a green trail until it hits an enemy or a block.
 * The arrow is drawn with particles. Tuning numbers are at the top.
 */
public final class Thornshot {
    // ---- tuning ----
    private static final double SPEED = 3.0;           // blocks per tick (a fully drawn vanilla arrow is about 3)
    private static final int MAX_TICKS = 20;           // 60 blocks of range
    private static final float DAMAGE = 6.0f;          // 3 hearts
    private static final double HIT_RADIUS = 0.4;

    private static final class Bolt {
        ServerLevel level;
        UUID owner;
        Vec3 pos;
        Vec3 dir;
        Vec3 side;
        int age = 0;
    }

    private static final List<Bolt> ACTIVE = new ArrayList<>();

    private Thornshot() {
    }

    public static void init() {
        ServerTickEvents.END_SERVER_TICK.register(server -> {
            Iterator<Bolt> it = ACTIVE.iterator();
            while (it.hasNext()) {
                if (tick(it.next())) {
                    it.remove();
                }
            }
        });
    }

    private static Vec3 nockPoint(ServerPlayer player) {
        return player.getEyePosition().add(player.getLookAngle().scale(1.0)).add(0.0, -0.2, 0.0);
    }

    /** While drawing: green energy streams in from all around toward the arrow's spot. */
    public static void charge(ServerPlayer player, int chargedTicks) {
        ServerLevel level = (ServerLevel) player.level();
        Vec3 center = nockPoint(player);
        ThreadLocalRandom rng = ThreadLocalRandom.current();
        int count = 2 + chargedTicks / 5;
        for (int i = 0; i < count; i++) {
            Vec3 offset = new Vec3(rng.nextDouble(-1, 1), rng.nextDouble(-1, 1), rng.nextDouble(-1, 1));
            if (offset.lengthSqr() < 1.0e-4) {
                continue;
            }
            Vec3 q = center.add(offset.normalize().scale(1.4));
            Vec3 v = center.subtract(q).scale(0.12);
            level.sendParticles(ParticleTypes.HAPPY_VILLAGER, q.x, q.y, q.z, 0, v.x, v.y, v.z, 1.0);
        }
        level.sendParticles(ParticleTypes.COMPOSTER, center.x, center.y, center.z, 1, 0.15, 0.15, 0.15, 0.0);
    }

    /** Releases the energy arrow. */
    public static void fire(ServerPlayer player) {
        ServerLevel level = (ServerLevel) player.level();
        Vec3 dir = player.getLookAngle().normalize();
        Vec3 side = new Vec3(-dir.z, 0.0, dir.x);
        side = side.lengthSqr() < 1.0e-4 ? new Vec3(1.0, 0.0, 0.0) : side.normalize();

        Bolt b = new Bolt();
        b.level = level;
        b.owner = player.getUUID();
        b.dir = dir;
        b.side = side;
        b.pos = player.getEyePosition().add(dir.scale(1.2)).add(0.0, -0.2, 0.0);
        ACTIVE.add(b);

        level.playSound(null, player.getX(), player.getY(), player.getZ(),
                SoundEvents.ARROW_SHOOT, SoundSource.PLAYERS, 1.0f, 1.0f);
    }

    /** Returns true when this arrow is finished. */
    private static boolean tick(Bolt b) {
        Player owner = b.level.getPlayerByUUID(b.owner);
        if (owner == null || !owner.isAlive()) {
            return true;
        }

        // fly in half-block steps so it cannot skip through walls or thin enemies
        int steps = (int) Math.round(SPEED / 0.5);
        for (int i = 0; i < steps; i++) {
            Vec3 next = b.pos.add(b.dir.scale(0.5));
            if (isSolid(b, next)) {
                puff(b, b.pos);
                return true;
            }
            b.pos = next;

            // green trail left behind the arrow
            b.level.sendParticles(ParticleTypes.HAPPY_VILLAGER, b.pos.x, b.pos.y, b.pos.z, 1, 0.05, 0.05, 0.05, 0.0);
            if (i % 2 == 0) {
                b.level.sendParticles(ParticleTypes.COMPOSTER, b.pos.x, b.pos.y, b.pos.z, 1, 0.08, 0.08, 0.08, 0.0);
            }

            LivingEntity hit = firstEntity(b, owner);
            if (hit != null) {
                DamageSource source = b.level.damageSources().playerAttack(owner);
                hit.hurtServer(b.level, source, DAMAGE);
                puff(b, b.pos);
                return true;
            }
        }

        drawArrow(b);

        b.age++;
        if (b.age >= MAX_TICKS) {
            puff(b, b.pos);
            return true;
        }
        return false;
    }

    private static LivingEntity firstEntity(Bolt b, Player owner) {
        AABB box = new AABB(b.pos, b.pos).inflate(HIT_RADIUS);
        LivingEntity hit = null;
        double best = Double.MAX_VALUE;
        for (LivingEntity e : b.level.getEntitiesOfClass(LivingEntity.class, box,
                e -> e != owner && e.isAlive() && !e.isSpectator())) {
            double d = e.distanceToSqr(b.pos);
            if (d < best) {
                best = d;
                hit = e;
            }
        }
        return hit;
    }

    private static boolean isSolid(Bolt b, Vec3 p) {
        BlockPos bp = BlockPos.containing(p);
        return !b.level.getBlockState(bp).getCollisionShape(b.level, bp).isEmpty();
    }

    /** A small glowing arrow shape: shaft, head and two feathers, all made of green particles. */
    private static void drawArrow(Bolt b) {
        for (int k = 0; k < 6; k++) {
            Vec3 p = b.pos.subtract(b.dir.scale(0.25 * k));
            b.level.sendParticles(ParticleTypes.HAPPY_VILLAGER, p.x, p.y, p.z, 1, 0.0, 0.0, 0.0, 0.0);
        }
        Vec3 head = b.pos.add(b.dir.scale(0.3));
        b.level.sendParticles(ParticleTypes.HAPPY_VILLAGER, head.x, head.y, head.z, 1, 0.0, 0.0, 0.0, 0.0);
        Vec3 barbBase = b.pos.subtract(b.dir.scale(0.1));
        for (int sign = -1; sign <= 1; sign += 2) {
            Vec3 barb = barbBase.add(b.side.scale(0.2 * sign));
            b.level.sendParticles(ParticleTypes.HAPPY_VILLAGER, barb.x, barb.y, barb.z, 1, 0.0, 0.0, 0.0, 0.0);
            Vec3 tail = b.pos.subtract(b.dir.scale(1.3)).add(b.side.scale(0.15 * sign));
            b.level.sendParticles(ParticleTypes.COMPOSTER, tail.x, tail.y, tail.z, 1, 0.0, 0.0, 0.0, 0.0);
        }
    }

    private static void puff(Bolt b, Vec3 p) {
        b.level.sendParticles(ParticleTypes.HAPPY_VILLAGER, p.x, p.y, p.z, 20, 0.35, 0.35, 0.35, 0.1);
        b.level.sendParticles(ParticleTypes.COMPOSTER, p.x, p.y, p.z, 15, 0.3, 0.3, 0.3, 0.05);
    }
}
