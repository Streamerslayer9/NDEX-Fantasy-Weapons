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
 * "Tidal Thrust", with 3D pixel-art effects (see Fx; the pictures are cut from blue_vfx_sheet.png):
 *
 *  1. pull back   you are held in place while the trident is pulled back
 *  2. gather      a water ring closes in and a swirl spins up around the trident, with droplets
 *                 flying in and being absorbed
 *  3. thrust      the rings burst forward and a streak of water (blue_thrust) shoots out of the tip
 *  4. wave        a big curling wave (blue_wave) rolls toward the enemies, growing as it goes, leaving
 *                 ribbons of water (blue_ribbon) hanging behind it; it passes through enemies, hurting
 *                 each one once, and ends in a splash (blue_splash)
 *
 * Tuning numbers are at the top.
 */
public final class TidalThrust {
    // ---- tuning ----
    private static final int WINDUP_TICKS = 10;        // 0.5 seconds
    private static final double SPEED = 1.0;           // wave speed, blocks per tick
    private static final int MAX_TICKS = 16;           // 16 blocks of range
    private static final double HALF_WIDTH = 2.0;      // wave is 4 blocks wide
    private static final double HALF_HEIGHT = 0.75;    // and 1.5 blocks high
    private static final float DAMAGE = 14.0f;         // 7 hearts (every enemy the wave passes through, once)
    private static final double PUSH = 0.8;
    private static final double PUSH_UP = 0.3;

    // ---- effects ----
    private static final double HEAD_FORWARD = 1.5;    // the gathering happens this far in front of you
    private static final double RING_SIZE = 2.6;       // blocks across when it appears (then it closes in)
    private static final double RING_END_SIZE = 1.4;
    private static final double SWIRL_SIZE = 1.6;      // blocks across, fully charged
    private static final double RING_SPIN = 30.0;      // degrees per 2 ticks (one way)
    private static final double SWIRL_SPIN = -55.0;    // faster, the other way
    private static final double THRUST_LENGTH = 3.6;   // the streak out of the trident tip
    private static final double WAVE_WIDTH = 4.4;      // the wave picture facing you, in blocks (the hit area is 4 wide)
    private static final double WAVE_HEIGHT = WAVE_WIDTH * 37.0 / 63.0;
    private static final double WAVE_SIDE_LENGTH = 3.4;     // the side view of the wave
    private static final double WAVE_SIDE_HEIGHT = WAVE_SIDE_LENGTH * 37.0 / 63.0;
    private static final double WAVE_START_SCALE = 0.7;     // the wave starts this fraction of full size and swells
    private static final double WAVE_LIFT = 0.35;           // raises the picture so it does not sink into the floor
    private static final double RIBBON_LENGTH = 3.8;        // water left hanging behind the wave

    private static final DustParticleOptions BLUE = new DustParticleOptions(0x4FC3F7, 1.3f);

    private static final class Windup {
        ServerLevel level;
        String ring, swirl;                  // the pictures spinning around the trident
        double angRing, angSwirl;
        double[] qRing, qSwirl;
        int age = 0;
    }

    private static final class Wave {
        ServerLevel level;
        UUID owner;
        Vec3 pos;
        Vec3 f, s, u;       // forward, sideways (horizontal), up
        String front, side; // the two pictures of the wave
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
                if (player == null || !player.isAlive()) {
                    removeRings(entry.getValue());
                    wi.remove();
                } else if (windupTick(player, entry.getValue())) {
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
        Windup w = new Windup();
        w.level = (ServerLevel) player.level();
        WINDUPS.put(player.getUUID(), w);
        return true;
    }

    /** Removes the pictures still spinning around the trident (used when the player disappears mid-windup). */
    private static void removeRings(Windup w) {
        if (w.ring != null) {
            Fx.kill(w.level, w.ring);
            Fx.kill(w.level, w.swirl);
        }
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
        Vec3 head = center(player).add(s.scale(0.45)).add(f.scale(HEAD_FORWARD));
        double p = Math.min(1.0, w.age / (double) WINDUP_TICKS);
        ThreadLocalRandom rng = ThreadLocalRandom.current();

        // sound: water gathering - a rising riptide charge, then bubbling swirls while it builds
        if (w.age == 1) {
            Sfx.play(level, "item.trident.riptide_1", hand, 1.1f, 0.9f);
            Sfx.later(level, 1, "block.conduit.activate", hand, 0.9f, 1.4f);
            Sfx.later(level, 3, "ambient.underwater.enter", hand, 0.8f, 1.2f);
        }
        if (w.age % 3 == 0) {
            Sfx.play(level, "block.bubble_column.upwards_inside", hand, 0.7f, 0.8f + 0.6f * (float) p);
        }
        if (w.age == WINDUP_TICKS - 3) {
            Sfx.play(level, "item.trident.riptide_3", hand, 0.9f, 1.3f);
        }

        // ----- the water ring and swirl appear around the trident
        if (w.ring == null) {
            w.ring = Fx.newTag("tri_ring");
            w.swirl = Fx.newTag("tri_swirl");
            w.qRing = Fx.ringRotation(f, 0.0);
            w.qSwirl = Fx.ringRotation(f, 0.0);
            Fx.summon(level, w.ring, "blue_ring", head,
                    Fx.tf(w.qRing, RING_SIZE * 0.5, 1.0, RING_SIZE * 0.5, Vec3.ZERO), false, true);
            Fx.summon(level, w.swirl, "blue_swirl", head,
                    Fx.tf(w.qSwirl, SWIRL_SIZE * 0.3, 1.0, SWIRL_SIZE * 0.3, Vec3.ZERO), false, true);
        }
        Fx.teleport(level, w.ring, head);
        Fx.teleport(level, w.swirl, head);

        // every 2 ticks: spin (opposite ways, different speeds); the ring closes in, the swirl grows
        if (w.age % 2 == 0) {
            w.angRing += Math.toRadians(RING_SPIN);
            w.angSwirl += Math.toRadians(SWIRL_SPIN);
            w.qRing = Fx.sameSide(w.qRing, Fx.ringRotation(f, w.angRing));
            w.qSwirl = Fx.sameSide(w.qSwirl, Fx.ringRotation(f, w.angSwirl));
            double ring = RING_SIZE + (RING_END_SIZE - RING_SIZE) * p;
            double swirl = SWIRL_SIZE * (0.3 + 0.7 * p);
            Fx.animate(level, w.ring, 2, Fx.tf(w.qRing, ring, 1.0, ring, Vec3.ZERO));
            Fx.animate(level, w.swirl, 2, Fx.tf(w.qSwirl, swirl, 1.0, swirl, Vec3.ZERO));
        }

        // droplets of water fly in and are absorbed (more of them as the energy builds)
        droplet(level, head, rng);
        if (p > 0.5) {
            droplet(level, head, rng);
        }

        // a few small particles on top of the pictures
        int count = 1 + w.age / 3;
        for (int i = 0; i < count; i++) {
            Vec3 off = new Vec3(rng.nextDouble(-1, 1), rng.nextDouble(-1, 1), rng.nextDouble(-1, 1));
            if (off.lengthSqr() < 1.0e-4) {
                continue;
            }
            Vec3 q = hand.add(off.normalize().scale(1.3));
            Vec3 v = hand.subtract(q).scale(0.12);
            level.sendParticles(ParticleTypes.SPLASH, q.x, q.y, q.z, 0, v.x, v.y, v.z, 1.0);
        }
        level.sendParticles(BLUE, hand.x, hand.y, hand.z, 2, 0.25, 0.25, 0.25, 0.0);
        level.sendParticles(ParticleTypes.BUBBLE, hand.x, hand.y, hand.z, 1, 0.3, 0.3, 0.3, 0.0);

        if (w.age < WINDUP_TICKS) {
            return false;
        }

        // ===== thrust: the rings burst forward and go, a streak of water shoots out of the tip =====
        Fx.animate(level, w.ring, 3, Fx.tf(w.qRing, RING_END_SIZE * 1.8, 1.0, RING_END_SIZE * 1.8, f.scale(0.8)));
        Fx.animate(level, w.swirl, 3, Fx.tf(w.qSwirl, SWIRL_SIZE * 1.8, 1.0, SWIRL_SIZE * 1.8, f.scale(0.8)));
        Fx.killLater(level, 4, w.ring);
        Fx.killLater(level, 4, w.swirl);

        Vec3 tip = center(player).add(f.scale(1.6));
        // sound: the thrust - a trident throw and a big rush of water
        Sfx.play(level, "item.trident.throw", tip, 1.4f, 0.8f);
        Sfx.play(level, "entity.player.splash.high_speed", tip, 1.3f, 0.9f);
        Sfx.later(level, 1, "item.trident.riptide_2", tip, 1.1f, 1.0f);
        thrustStreak(level, tip, f);
        level.sendParticles(ParticleTypes.SPLASH, tip.x, tip.y, tip.z, 25, 0.4, 0.4, 0.4, 0.2);
        level.sendParticles(BLUE, tip.x, tip.y, tip.z, 15, 0.4, 0.4, 0.4, 0.0);
        level.sendParticles(ParticleTypes.BUBBLE, tip.x, tip.y, tip.z, 12, 0.4, 0.4, 0.4, 0.1);

        // ===== the wave is released =====
        Wave wave = new Wave();
        wave.level = level;
        wave.owner = player.getUUID();
        wave.f = f;
        wave.s = s;
        wave.u = s.cross(f).normalize();
        wave.pos = tip;
        spawnWavePictures(wave);
        WAVES.add(wave);
        return true;
    }

    // ---------------------------------------------------------------- pictures

    /** A droplet that starts a little way off, is pulled into the trident, shrinking as it goes. */
    private static void droplet(ServerLevel level, Vec3 target, ThreadLocalRandom rng) {
        Vec3 start = target.add(Fx.randomDirection(rng).scale(rng.nextDouble(1.4, 2.1)));
        double size = rng.nextDouble(0.35, 0.55);
        boolean cluster = rng.nextInt(4) == 0;
        String tag = Fx.newTag("tri_drop");
        // glides over 5 ticks: summoned with a 5-tick teleport time, then sent to the trident one tick later
        Fx.summon(level, tag, cluster ? "blue_drops" : "blue_droplet", start,
                Fx.tf(Fx.NO_ROTATION, size, size * (cluster ? 0.65 : 1.1), size * 0.5, Vec3.ZERO), true, 5);
        Fx.teleportLater(level, 1, tag, target);
        Fx.animateLater(level, 1, tag, 5,
                Fx.tf(Fx.NO_ROTATION, size * 0.2, size * 0.2, size * 0.1, Vec3.ZERO));
        Fx.killLater(level, 7, tag);
    }

    /** The streak of water that shoots out of the trident tip as you thrust. */
    private static void thrustStreak(ServerLevel level, Vec3 tip, Vec3 f) {
        double len = THRUST_LENGTH;
        double[] q = Fx.arrowRotation(f);
        String tag = Fx.newTag("tri_thrust");
        // the picture is 2:1, so its width and height are half its length
        Fx.summon(level, tag, "blue_thrust", tip.add(f.scale(0.3)),
                Fx.tf(q, len * 0.4, len * 0.2, len * 0.2, Vec3.ZERO), false, false);
        Fx.animateLater(level, 1, tag, 3, Fx.tf(q, len, len * 0.5, len * 0.5, f.scale(1.2)));
        Fx.animateLater(level, 4, tag, 2, Fx.tf(q, len * 0.5, len * 0.12, len * 0.12, f.scale(3.2)));
        Fx.killLater(level, 6, tag);
    }

    /**
     * The wave is two standing copies of the same picture crossing each other: one faces you (you see it
     * rolling away), one is the side view (the curl points the way it travels). Each glides the whole
     * distance by itself (one command; the client animates it) and swells while it goes.
     */
    private static void spawnWavePictures(Wave w) {
        ServerLevel level = w.level;
        w.front = Fx.newTag("tri_wave_f");
        w.side = Fx.newTag("tri_wave_s");
        double[] qFront = Fx.frame(w.s, w.u, w.s.cross(w.u));
        double[] qSide = Fx.arrowRotation(w.f);
        Vec3 lift = new Vec3(0.0, WAVE_LIFT, 0.0);
        Vec3 travel = w.f.scale(SPEED * MAX_TICKS).add(lift);
        double k = WAVE_START_SCALE;
        Fx.summon(level, w.front, "blue_wave", w.pos,
                Fx.tf(qFront, WAVE_WIDTH * k, WAVE_HEIGHT * k, 1.0, lift), false, false);
        Fx.summon(level, w.side, "blue_wave", w.pos,
                Fx.tf(qSide, WAVE_SIDE_LENGTH * k, WAVE_SIDE_HEIGHT * k, 1.0, lift), false, false);
        Fx.animateLater(level, 1, w.front, MAX_TICKS, Fx.tf(qFront, WAVE_WIDTH, WAVE_HEIGHT, 1.0, travel));
        Fx.animateLater(level, 1, w.side, MAX_TICKS, Fx.tf(qSide, WAVE_SIDE_LENGTH, WAVE_SIDE_HEIGHT, 1.0, travel));
    }

    /** Ribbons of water left hanging behind the wave; each one shrinks away by itself. */
    private static void ribbon(Wave w, ThreadLocalRandom rng) {
        double len = RIBBON_LENGTH * rng.nextDouble(0.8, 1.1);
        double thick = len * 20.0 / 80.0;                       // the picture is 4:1
        double[] q = Fx.arrowRotation(w.f);
        Vec3 at = w.pos.subtract(w.f.scale(len * 0.5 + 0.8))
                .add(w.s.scale(rng.nextDouble(-1.5, 1.5)))
                .add(w.u.scale(rng.nextDouble(-0.3, 0.5)));
        String tag = Fx.newTag("tri_ribbon");
        Fx.summon(w.level, tag, "blue_ribbon", at, Fx.tf(q, len, thick, thick, Vec3.ZERO), false, false);
        Fx.animateLater(w.level, 1, tag, 6, Fx.tf(q, len * 0.25, thick * 0.3, thick * 0.3, w.f.scale(-0.6)));
        Fx.killLater(w.level, 8, tag);
    }

    /** A burst of water (always facing the camera) that swells and goes. */
    private static void splashPicture(ServerLevel level, Vec3 at, double size) {
        String tag = Fx.newTag("tri_splash");
        double h = 25.0 / 35.0;                                  // the picture is 35:25
        Fx.summon(level, tag, "blue_splash", at,
                Fx.tf(Fx.NO_ROTATION, size * 0.35, size * 0.35 * h, size * 0.2, Vec3.ZERO), true, false);
        Fx.animateLater(level, 1, tag, 3, Fx.tf(Fx.NO_ROTATION, size, size * h, size * 0.5, Vec3.ZERO));
        Fx.killLater(level, 5, tag);
    }

    private static void removeWave(Wave w) {
        Fx.kill(w.level, w.front);
        Fx.kill(w.level, w.side);
    }

    /** Returns true when this wave is finished. */
    private static boolean waveTick(Wave w) {
        Player owner = w.level.getPlayerByUUID(w.owner);
        if (owner == null || !owner.isAlive()) {
            removeWave(w);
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
        // the rolling wave: flowing water that travels with it
        if (w.age % 3 == 0) {
            Sfx.play(w.level, "entity.player.swim", w.pos, 0.9f, 0.6f);
        }
        if (w.age % 5 == 1) {
            Sfx.play(w.level, "block.water.ambient", w.pos, 1.0f, 1.0f);
        }
        if (w.age % 2 == 0) {
            ribbon(w, ThreadLocalRandom.current());
        }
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

    /** A few particles along the wave, on top of its pictures: the edges trail behind the middle. */
    private static void draw(Wave w) {
        int n = 0;
        for (double s = -HALF_WIDTH; s <= HALF_WIDTH + 1.0e-6; s += 0.8) {
            double bow = -0.35 * (s * s) / (HALF_WIDTH * HALF_WIDTH);
            for (double h = -HALF_HEIGHT; h <= HALF_HEIGHT + 1.0e-6; h += 0.75) {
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
        DamageSource source = w.level.damageSources().indirectMagic(owner, owner);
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
            Sfx.play(w.level, "item.trident.hit", e.position(), 1.2f, 0.9f);
            Sfx.play(w.level, "entity.generic.splash", e.position(), 1.2f, 0.8f);
            splashPicture(w.level, new Vec3(e.getX(), e.getY() + e.getBbHeight() * 0.5, e.getZ()), 2.0);
            w.level.sendParticles(ParticleTypes.SPLASH, e.getX(), e.getY() + e.getBbHeight() * 0.5, e.getZ(),
                    25, 0.3, 0.4, 0.3, 0.2);
            w.level.sendParticles(BLUE, e.getX(), e.getY() + e.getBbHeight() * 0.5, e.getZ(),
                    15, 0.3, 0.4, 0.3, 0.0);
        }
    }

    /** The wave ends in a splash. */
    private static void splash(Wave w, Vec3 p) {
        removeWave(w);
        // the wave crashes: a splash, bubbles popping
        Sfx.play(w.level, "entity.generic.splash", p, 1.5f, 0.7f);
        Sfx.play(w.level, "entity.dolphin.splash", p, 1.2f, 0.8f);
        Sfx.later(w.level, 2, "block.bubble_column.bubble_pop", p, 1.0f, 1.0f);
        Sfx.later(w.level, 3, "item.bucket.empty", p, 0.8f, 0.8f);
        splashPicture(w.level, p, 3.2);
        w.level.sendParticles(ParticleTypes.SPLASH, p.x, p.y, p.z, 50, 1.0, 0.6, 1.0, 0.2);
        w.level.sendParticles(BLUE, p.x, p.y, p.z, 30, 1.0, 0.6, 1.0, 0.0);
        w.level.sendParticles(ParticleTypes.BUBBLE, p.x, p.y, p.z, 20, 0.8, 0.5, 0.8, 0.1);
    }
}
