package com.example.fantasyweapons;

import net.fabricmc.fabric.api.event.lifecycle.v1.ServerTickEvents;
import net.minecraft.core.particles.DustParticleOptions;
import net.minecraft.core.particles.ParticleTypes;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.damagesource.DamageSource;
import net.minecraft.world.entity.LivingEntity;
import net.minecraft.world.phys.AABB;
import net.minecraft.world.phys.Vec3;

import java.util.HashMap;
import java.util.HashSet;
import java.util.Iterator;
import java.util.Map;
import java.util.Set;
import java.util.UUID;

/**
 * "Crimson Cleave": a short windup with red energy gathering at the axe, a red flash, then a
 * powerful diagonal swing (upper right to lower left) that leaves a red energy trail and hurts
 * everything it sweeps through. Tuning numbers are at the top.
 */
public final class CrimsonCleave {
    // ---- tuning ----
    private static final int WINDUP_TICKS = 8;         // 0.4 seconds
    private static final int SWING_TICKS = 5;          // the sweep itself
    private static final double REACH = 4.0;           // blocks
    private static final double ARC_DEGREES = 60.0;    // sweeps from +60 to -60 degrees
    private static final double THICKNESS = 1.5;       // how far above/below the slash plane still counts
    private static final float DAMAGE = 9.0f;          // 4.5 hearts
    private static final double KNOCKBACK = 0.5;
    private static final double KNOCKUP = 0.25;

    private static final DustParticleOptions RED = new DustParticleOptions(0xE01010, 1.3f);

    private static final class State {
        int age = 0;
        Vec3 f, r, u, d, n;                  // swing frame: forward, right, up, diagonal (up-right), plane normal
        final Set<UUID> hit = new HashSet<>();
    }

    private static final Map<UUID, State> ACTIVE = new HashMap<>();

    private CrimsonCleave() {
    }

    public static void init() {
        ServerTickEvents.END_SERVER_TICK.register(server -> {
            Iterator<Map.Entry<UUID, State>> it = ACTIVE.entrySet().iterator();
            while (it.hasNext()) {
                Map.Entry<UUID, State> entry = it.next();
                ServerPlayer player = server.getPlayerList().getPlayer(entry.getKey());
                if (player == null || !player.isAlive() || tick(player, entry.getValue())) {
                    it.remove();
                }
            }
        });
    }

    /** Begins the ability. Returns false if the player is already mid-swing. */
    public static boolean start(ServerPlayer player) {
        if (ACTIVE.containsKey(player.getUUID())) {
            return false;
        }
        ACTIVE.put(player.getUUID(), new State());
        return true;
    }

    private static Vec3 center(ServerPlayer p) {
        return new Vec3(p.getX(), p.getY() + 1.0, p.getZ());
    }

    private static Vec3 frameHand(ServerPlayer p) {
        Vec3 f = p.getLookAngle().normalize();
        Vec3 r = new Vec3(-f.z, 0.0, f.x);
        r = r.lengthSqr() < 1.0e-4 ? new Vec3(1.0, 0.0, 0.0) : r.normalize();
        Vec3 u = r.cross(f).normalize();
        // the axe starts pulled back: up, to the right and slightly behind
        return center(p).add(r.scale(0.6)).add(u.scale(0.6)).subtract(f.scale(0.2));
    }

    /** Returns true when this swing is finished. */
    private static boolean tick(ServerPlayer player, State s) {
        ServerLevel level = (ServerLevel) player.level();
        s.age++;

        if (s.age <= WINDUP_TICKS) {
            // held in place while the axe is pulled back
            Vec3 m = player.getDeltaMovement();
            player.setDeltaMovement(0.0, m.y, 0.0);
            player.hurtMarked = true;

            // red energy gathers tightly around the axe
            Vec3 h = frameHand(player);
            level.sendParticles(RED, h.x, h.y, h.z, 3 + s.age / 2, 0.25, 0.25, 0.25, 0.0);
            level.sendParticles(ParticleTypes.CRIMSON_SPORE, h.x, h.y, h.z, 2, 0.3, 0.3, 0.3, 0.0);

            if (s.age == WINDUP_TICKS) {
                // the axe glows red for a moment
                level.sendParticles(RED, h.x, h.y, h.z, 50, 0.45, 0.45, 0.45, 0.0);
                level.sendParticles(ParticleTypes.CRIT, h.x, h.y, h.z, 20, 0.4, 0.4, 0.4, 0.3);
                // lock the swing direction
                Vec3 f = player.getLookAngle().normalize();
                Vec3 r = new Vec3(-f.z, 0.0, f.x);
                r = r.lengthSqr() < 1.0e-4 ? new Vec3(1.0, 0.0, 0.0) : r.normalize();
                Vec3 u = r.cross(f).normalize();
                s.f = f;
                s.r = r;
                s.u = u;
                s.d = r.add(u).normalize();
                s.n = f.cross(s.d).normalize();
            }
            return false;
        }

        // the swing: the blade sweeps from upper right (+angle) to lower left (-angle)
        int k = s.age - WINDUP_TICKS - 1;
        double per = (2.0 * ARC_DEGREES) / SWING_TICKS;
        double a0 = ARC_DEGREES - per * k;
        double a1 = a0 - per;
        Vec3 o = center(player);

        // red trail along the whole sweep of this tick
        for (int sub = 0; sub < 4; sub++) {
            double ang = Math.toRadians(a0 - per * (sub + 0.5) / 4.0);
            double ca = Math.cos(ang);
            double sa = Math.sin(ang);
            for (double rad = 1.5; rad <= REACH + 1.0e-6; rad += 0.5) {
                Vec3 p = o.add(s.f.scale(rad * ca)).add(s.d.scale(rad * sa));
                level.sendParticles(RED, p.x, p.y, p.z, 1, 0.03, 0.03, 0.03, 0.0);
            }
            Vec3 tip = o.add(s.f.scale(REACH * ca)).add(s.d.scale(REACH * sa));
            level.sendParticles(ParticleTypes.CRIT, tip.x, tip.y, tip.z, 2, 0.05, 0.05, 0.05, 0.1);
            level.sendParticles(ParticleTypes.CRIMSON_SPORE, tip.x, tip.y, tip.z, 2, 0.1, 0.1, 0.1, 0.0);
        }

        damage(player, level, s, o, a0, a1);
        return k >= SWING_TICKS - 1;
    }

    /** Hurts everything inside the slice of the arc swept during this tick. */
    private static void damage(ServerPlayer player, ServerLevel level, State s, Vec3 o, double a0, double a1) {
        DamageSource source = level.damageSources().playerAttack(player);
        AABB box = new AABB(o, o).inflate(REACH + 1.5);
        for (LivingEntity e : level.getEntitiesOfClass(LivingEntity.class, box,
                e -> e != player && e.isAlive() && !e.isSpectator())) {
            if (s.hit.contains(e.getUUID())) {
                continue;
            }
            Vec3 v = e.getBoundingBox().getCenter().subtract(o);
            double a = v.dot(s.f);
            double b = v.dot(s.d);
            double c = v.dot(s.n);
            double dist = Math.sqrt(a * a + b * b);
            if (dist < 0.3 || dist > REACH + 0.5 || Math.abs(c) > THICKNESS) {
                continue;
            }
            double angle = Math.toDegrees(Math.atan2(b, a));
            if (angle > a0 + 8.0 || angle < a1 - 8.0) {
                continue;
            }
            s.hit.add(e.getUUID());
            e.hurtServer(level, source, DAMAGE);
            Vec3 flat = new Vec3(s.f.x, 0.0, s.f.z);
            flat = flat.lengthSqr() < 1.0e-4 ? Vec3.ZERO : flat.normalize();
            e.setDeltaMovement(e.getDeltaMovement().add(flat.x * KNOCKBACK, KNOCKUP, flat.z * KNOCKBACK));
            e.hurtMarked = true;
            level.sendParticles(RED, e.getX(), e.getY() + e.getBbHeight() * 0.5, e.getZ(), 25, 0.3, 0.4, 0.3, 0.0);
            level.sendParticles(ParticleTypes.CRIT, e.getX(), e.getY() + e.getBbHeight() * 0.5, e.getZ(), 15, 0.3, 0.4, 0.3, 0.3);
        }
    }
}
