package com.example.fantasyweapons;

import net.fabricmc.fabric.api.event.lifecycle.v1.ServerTickEvents;
import net.minecraft.core.BlockPos;
import net.minecraft.core.particles.DustParticleOptions;
import net.minecraft.core.particles.ParticleTypes;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.damagesource.DamageSource;
import net.minecraft.world.entity.LivingEntity;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.phys.AABB;
import net.minecraft.world.phys.Vec3;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.Iterator;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.ThreadLocalRandom;

/**
 * "Tidal Thrust": blue water energy gathers around the trident while you are held in place,
 * you thrust forward, and a wave of blue water rolls out in front of you, passing through
 * enemies and hurting each one once. Tuning numbers are at the top.
 */
public final class TidalThrust {
    // ---- tuning ----
    private static final int WINDUP_TICKS = 10;        // 0.5 seconds
    private static final double SPEED = 1.0;           // wave speed, blocks per tick
    private static final int MAX_TICKS = 16;           // 16 blocks of range
    private static final double HALF_WIDTH = 2.0;      // wave is 4 blocks wide
    private static final double HALF_HEIGHT = 0.75;    // and 1.5 blocks high
    private static final float DAMAGE = 6.0f;          // 3 hearts
    private static final double PUSH = 0.8;
    private static final double PUSH_UP = 0.3;

    private static final DustParticleOptions BLUE = new DustParticleOptions(0x4FC3F7, 1.3f);

    private static final class Windup {
        int age = 0;
    }

    private static final class Wave {
        ServerLevel level;
        UUID owner;
        Vec3 pos;
        Vec3 f, s, u;       // forward, sideways (horizontal), up
        int age = 0;
        final Set<UUID> hit = new HashSet<>();
    }

    private static final Map<UUID, Windup> WINDUPS = new HashMap<>();
    private static final List<Wave> WAVES = new ArrayList<>();

    private TidalThrust() {
    }

    public static void init() {
        ServerTickEvents.END_SERVER_TICK.register(server -> {
            Iterator<Map.Entry<UUID, Windup>> wi = WINDUPS.entrySet().iterator();
            while (wi.hasNext()) {
                Map.Entry<UUID, Windup> entry = wi.next();
                ServerPlayer player = server.getPlayerList().getPlayer(entry.getKey());
                if (player == null || !player.isAlive() || windupTick(player, entry.getValue())) {
                    wi.remove();
                }
            }
            Iterator<Wave> it = WAVES.iterator();
            while (it.hasNext()) {
                if (waveTick(it.next())) {
                    it.remove();
                }
            }
        });
    }

    /** Begins the ability. Returns false if the player is already mid-thrust. */
    public static boolean start(ServerPlayer player) {
        if (WINDUPS.containsKey(player.getUUID())) {
            return false;
        }
        WINDUPS.put(player.getUUID(), new Windup());
        return true;
    }

    private static Vec3 center(ServerPlayer p) {
        return new Vec3(p.getX(), p.getY() + 1.0, p.getZ());
    }

    private static Vec3 sideOf(Vec3 f) {
        Vec3 s = new Vec3(-f.z, 0.0, f.x);
        return s.lengthSqr() < 1.0e-4 ? new Vec3(1.0, 0.0, 0.0) : s.normalize();
    }

    /** Returns true when the windup is over (the wave has been released). */
    private static boolean windupTick(ServerPlayer player, Windup w) {
        ServerLevel level = (ServerLevel) player.level();
        w.age++;

        // held in place while the trident is pulled back
        Vec3 m = player.getDeltaMovement();
        player.setDeltaMovement(0.0, m.y, 0.0);
        player.hurtMarked = true;

        Vec3 f = player.getLookAngle().normalize();
        Vec3 s = sideOf(f);
        Vec3 hand = center(player).add(s.scale(0.5)).add(f.scale(0.6));

        // blue water energy streams in toward the trident
        ThreadLocalRandom rng = ThreadLocalRandom.current();
        int count = 2 + w.age / 2;
        for (int i = 0; i < count; i++) {
            Vec3 off = new Vec3(rng.nextDouble(-1, 1), rng.nextDouble(-1, 1), rng.nextDouble(-1, 1));
            if (off.lengthSqr() < 1.0e-4) {
                continue;
            }
            Vec3 q = hand.add(off.normalize().scale(1.3));
            Vec3 v = hand.subtract(q).scale(0.12);
            level.sendParticles(ParticleTypes.SPLASH, q.x, q.y, q.z, 0, v.x, v.y, v.z, 1.0);
        }
        level.sendParticles(BLUE, hand.x, hand.y, hand.z, 3, 0.25, 0.25, 0.25, 0.0);
        level.sendParticles(ParticleTypes.BUBBLE, hand.x, hand.y, hand.z, 1, 0.3, 0.3, 0.3, 0.0);

        if (w.age < WINDUP_TICKS) {
            return false;
        }

        // thrust: flash of water at the tip, then the wave is released
        Vec3 tip = center(player).add(f.scale(1.6));
        level.sendParticles(ParticleTypes.SPLASH, tip.x, tip.y, tip.z, 40, 0.4, 0.4, 0.4, 0.2);
        level.sendParticles(BLUE, tip.x, tip.y, tip.z, 30, 0.4, 0.4, 0.4, 0.0);
        level.sendParticles(ParticleTypes.BUBBLE, tip.x, tip.y, tip.z, 20, 0.4, 0.4, 0.4, 0.1);

        Wave wave = new Wave();
        wave.level = level;
        wave.owner = player.getUUID();
        wave.f = f;
        wave.s = s;
        wave.u = s.cross(f).normalize();
        wave.pos = tip;
        WAVES.add(wave);
        return true;
    }

    /** Returns true when this wave is finished. */
    private static boolean waveTick(Wave w) {
        Player owner = w.level.getPlayerByUUID(w.owner);
        if (owner == null || !owner.isAlive()) {
            return true;
        }

        for (int step = 0; step < 2; step++) {
            Vec3 next = w.pos.add(w.f.scale(SPEED * 0.5));
            if (isSolid(w, next)) {
                splash(w, w.pos);
                return true;
            }
            w.pos = next;
        }

        draw(w);
        damage(w, owner);

        w.age++;
        if (w.age >= MAX_TICKS) {
            splash(w, w.pos);
            return true;
        }
        return false;
    }

    private static boolean isSolid(Wave w, Vec3 p) {
        BlockPos bp = BlockPos.containing(p);
        return !w.level.getBlockState(bp).getCollisionShape(w.level, bp).isEmpty();
    }

    /** A curved wall of blue water: the edges trail behind the middle. */
    private static void draw(Wave w) {
        int n = 0;
        for (double s = -HALF_WIDTH; s <= HALF_WIDTH + 1.0e-6; s += 0.5) {
            double bow = -0.35 * (s * s) / (HALF_WIDTH * HALF_WIDTH);
            for (double h = -HALF_HEIGHT; h <= HALF_HEIGHT + 1.0e-6; h += 0.5) {
                Vec3 p = w.pos.add(w.s.scale(s)).add(w.u.scale(h)).add(w.f.scale(bow));
                w.level.sendParticles(BLUE, p.x, p.y, p.z, 1, 0.05, 0.05, 0.05, 0.0);
                if (n % 2 == 0) {
                    w.level.sendParticles(ParticleTypes.SPLASH, p.x, p.y, p.z, 1, 0.1, 0.1, 0.1, 0.0);
                }
                if (n % 5 == 0) {
                    w.level.sendParticles(ParticleTypes.BUBBLE, p.x, p.y, p.z, 1, 0.1, 0.1, 0.1, 0.0);
                }
                n++;
            }
        }
    }

    /** Hurts each enemy the wave passes through, once. */
    private static void damage(Wave w, Player owner) {
        DamageSource source = w.level.damageSources().playerAttack(owner);
        AABB box = new AABB(w.pos, w.pos).inflate(HALF_WIDTH + 0.5, HALF_HEIGHT + 0.5, HALF_WIDTH + 0.5);
        for (LivingEntity e : w.level.getEntitiesOfClass(LivingEntity.class, box,
                e -> e != owner && e.isAlive() && !e.isSpectator())) {
            if (w.hit.contains(e.getUUID())) {
                continue;
            }
            Vec3 v = e.getBoundingBox().getCenter().subtract(w.pos);
            if (Math.abs(v.dot(w.s)) > HALF_WIDTH + 0.3
                    || Math.abs(v.dot(w.u)) > HALF_HEIGHT + 0.6
                    || Math.abs(v.dot(w.f)) > 1.2) {
                continue;
            }
            w.hit.add(e.getUUID());
            e.hurtServer(w.level, source, DAMAGE);
            Vec3 flat = new Vec3(w.f.x, 0.0, w.f.z);
            flat = flat.lengthSqr() < 1.0e-4 ? Vec3.ZERO : flat.normalize();
            e.setDeltaMovement(e.getDeltaMovement().add(flat.x * PUSH, PUSH_UP, flat.z * PUSH));
            e.hurtMarked = true;
            w.level.sendParticles(ParticleTypes.SPLASH, e.getX(), e.getY() + e.getBbHeight() * 0.5, e.getZ(),
                    25, 0.3, 0.4, 0.3, 0.2);
            w.level.sendParticles(BLUE, e.getX(), e.getY() + e.getBbHeight() * 0.5, e.getZ(),
                    15, 0.3, 0.4, 0.3, 0.0);
        }
    }

    /** The wave ends in a splash. */
    private static void splash(Wave w, Vec3 p) {
        w.level.sendParticles(ParticleTypes.SPLASH, p.x, p.y, p.z, 50, 1.0, 0.6, 1.0, 0.2);
        w.level.sendParticles(BLUE, p.x, p.y, p.z, 30, 1.0, 0.6, 1.0, 0.0);
        w.level.sendParticles(ParticleTypes.BUBBLE, p.x, p.y, p.z, 20, 0.8, 0.5, 0.8, 0.1);
    }
}
