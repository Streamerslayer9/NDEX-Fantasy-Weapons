package com.example.fantasyweapons;

import net.fabricmc.fabric.api.event.lifecycle.v1.ServerTickEvents;
import net.minecraft.core.BlockPos;
import net.minecraft.core.particles.ParticleTypes;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.damagesource.DamageSource;
import net.minecraft.world.entity.LivingEntity;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.phys.AABB;
import net.minecraft.world.phys.Vec3;

import java.util.ArrayList;
import java.util.Iterator;
import java.util.List;
import java.util.UUID;

/**
 * "Void Slash": a horizontal purple energy blade flies forward from the player and
 * disappears when it hits an enemy or a block. Tuning numbers are at the top.
 */
public final class VoidSlash {
    // ---- tuning ----
    private static final double SPEED = 1.0;           // blocks per tick
    private static final int MAX_TICKS = 15;           // 15 blocks of range
    private static final double HALF_WIDTH = 1.5;      // slash is 3 blocks wide
    private static final double CURVE = 0.3;           // how much the slash bows forward in the middle
    private static final float DAMAGE = 7.0f;          // 3.5 hearts

    private static final class Slash {
        ServerLevel level;
        UUID owner;
        Vec3 pos;
        Vec3 dir;      // travel direction
        Vec3 side;     // horizontal, sideways: the slash is drawn along this
        int age = 0;
    }

    private static final List<Slash> ACTIVE = new ArrayList<>();

    private VoidSlash() {
    }

    public static void init() {
        ServerTickEvents.END_SERVER_TICK.register(server -> {
            Iterator<Slash> it = ACTIVE.iterator();
            while (it.hasNext()) {
                if (tick(it.next())) {
                    it.remove();
                }
            }
        });
    }

    public static void fire(ServerPlayer player) {
        ServerLevel level = (ServerLevel) player.level();
        Vec3 dir = player.getLookAngle().normalize();
        Vec3 side = new Vec3(-dir.z, 0.0, dir.x);
        side = side.lengthSqr() < 1.0e-4 ? new Vec3(1.0, 0.0, 0.0) : side.normalize();

        Slash s = new Slash();
        s.level = level;
        s.owner = player.getUUID();
        s.dir = dir;
        s.side = side;
        s.pos = player.getEyePosition().add(dir.scale(1.0));
        ACTIVE.add(s);

        // the blade "glows" for the swing: purple burst around the sword hand
        Vec3 hand = player.getEyePosition().add(dir.scale(0.8)).add(0.0, -0.4, 0.0);
        level.sendParticles(ParticleTypes.WITCH, hand.x, hand.y, hand.z, 25, 0.35, 0.35, 0.35, 0.05);
        level.sendParticles(ParticleTypes.REVERSE_PORTAL, hand.x, hand.y, hand.z, 20, 0.3, 0.3, 0.3, 0.1);
    }

    /** Returns true when this slash is finished. */
    private static boolean tick(Slash s) {
        Player owner = s.level.getPlayerByUUID(s.owner);
        if (owner == null || !owner.isAlive()) {
            return true;
        }

        // move forward in two half-block steps so it cannot skip through thin walls
        for (int step = 0; step < 2; step++) {
            Vec3 next = s.pos.add(s.dir.scale(SPEED * 0.5));
            if (isSolid(s, next)) {
                puff(s, s.pos);
                return true;
            }
            s.pos = next;
        }

        draw(s);

        // first enemy touched
        AABB box = new AABB(s.pos, s.pos).inflate(HALF_WIDTH, 0.6, HALF_WIDTH);
        LivingEntity hit = null;
        double best = Double.MAX_VALUE;
        for (LivingEntity e : s.level.getEntitiesOfClass(LivingEntity.class, box,
                e -> e != owner && e.isAlive() && !e.isSpectator())) {
            double d = e.distanceToSqr(s.pos);
            if (d < best) {
                best = d;
                hit = e;
            }
        }
        if (hit != null) {
            DamageSource source = s.level.damageSources().playerAttack(owner);
            hit.hurtServer(s.level, source, DAMAGE);
            puff(s, s.pos);
            return true;
        }

        s.age++;
        if (s.age >= MAX_TICKS) {
            puff(s, s.pos);
            return true;
        }
        return false;
    }

    private static boolean isSolid(Slash s, Vec3 p) {
        BlockPos bp = BlockPos.containing(p);
        return !s.level.getBlockState(bp).getCollisionShape(s.level, bp).isEmpty();
    }

    /** Draws the horizontal crescent of void energy. */
    private static void draw(Slash s) {
        for (double t = -HALF_WIDTH; t <= HALF_WIDTH + 1.0e-6; t += 0.25) {
            double forward = CURVE * (1.0 - (t * t) / (HALF_WIDTH * HALF_WIDTH));
            Vec3 p = s.pos.add(s.side.scale(t)).add(s.dir.scale(forward));
            s.level.sendParticles(ParticleTypes.WITCH, p.x, p.y, p.z, 1, 0.02, 0.02, 0.02, 0.0);
            if (Math.round(t * 4.0) % 2 == 0) {
                s.level.sendParticles(ParticleTypes.PORTAL, p.x, p.y, p.z, 2, 0.05, 0.05, 0.05, 0.2);
            }
        }
    }

    /** The slash disappears in a small purple puff. */
    private static void puff(Slash s, Vec3 p) {
        s.level.sendParticles(ParticleTypes.REVERSE_PORTAL, p.x, p.y, p.z, 30, 0.4, 0.4, 0.4, 0.15);
        s.level.sendParticles(ParticleTypes.WITCH, p.x, p.y, p.z, 20, 0.4, 0.3, 0.4, 0.05);
    }
}
