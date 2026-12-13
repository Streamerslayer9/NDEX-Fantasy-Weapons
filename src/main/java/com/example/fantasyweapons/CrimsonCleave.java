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
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.ThreadLocalRandom;

/**
 * "Crimson Cleave": the Shadow Battle Axe's ability, with 3D pixel-art effects (see Fx):
 *
 *  1. pull back   the axe is pulled back and held in place; a short red glow (red_glow) flashes at the
 *                 axe head with a few red sparks - brief, not constant
 *  2. swing       a big red crescent slash (red_slash_0 ... red_slash_7) sweeps along the real diagonal path
 *                 of the axe, from upper right to lower left. It is NOT shown all at once: it is cut into
 *                 sections that are drawn in one after another behind the axe (tail first, head last) and
 *                 then fade away in the same order
 *  3. afterimage  smaller red streaks (red_afterimage) and fragments (red_particles) are left behind
 *                 the slash; each one fades on its own
 *  4. hit         a red impact burst (red_impact) on everything the swing cuts
 *
 * Tuning numbers are at the top.
 */
public final class CrimsonCleave {
    // ---- tuning ----
    private static final int WINDUP_TICKS = 8;         // 0.4 seconds
    private static final int SWING_TICKS = 8;          // the sweep itself (0.4 seconds); the slash is drawn in during this time
    private static final double REACH = 4.0;           // blocks
    private static final double ARC_DEGREES = 60.0;    // sweeps from +60 to -60 degrees
    private static final double THICKNESS = 1.5;       // how far above/below the slash plane still counts
    private static final float DAMAGE = 9.0f;          // 4.5 hearts
    private static final double KNOCKBACK = 0.5;
    private static final double KNOCKUP = 0.25;

    // ---- effects ----
    private static final int GLOW_FROM = 5;            // the glow appears at this windup tick (brief)
    private static final double GLOW_SIZE = 1.7;       // blocks across at its biggest
    private static final double SLASH_WIDTH = 4.6;     // size of the crescent picture in blocks
    private static final double SLASH_DEPTH = SLASH_WIDTH * 45.0 / 96.0;
    private static final double AFTERIMAGE_LENGTH = 2.4;
    private static final int SLASH_SECTIONS = 8;       // pieces the slash is drawn in; must match `slices` in tools/generate_effects.py
    private static final double SECTION_POP = 0.75;    // a new piece starts this size and grows to full size

    private static final DustParticleOptions RED = new DustParticleOptions(0xE01010, 1.3f);

    private static final class State {
        ServerLevel level;
        int age = 0;
        Vec3 f, r, u, d, n;                  // swing frame: forward, right, up, diagonal (up-right), plane normal
        Vec3 pivot;                          // where the swing is centred
        String glowTag, slashTag;            // slashTag is shared by every section of the slash
        double[] slashQ;
        int sections = 0;                    // how many sections of the slash are on screen so far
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
                State s = entry.getValue();
                ServerPlayer player = server.getPlayerList().getPlayer(entry.getKey());
                if (player == null || !player.isAlive()) {
                    cleanup(s);
                    it.remove();
                } else if (tick(player, s)) {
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
        State s = new State();
        s.level = (ServerLevel) player.level();
        ACTIVE.put(player.getUUID(), s);
        return true;
    }

    /** Removes any pictures still on screen (used when the player disappears mid-swing). */
    private static void cleanup(State s) {
        if (s.glowTag != null) {
            Fx.kill(s.level, s.glowTag);
        }
        if (s.slashTag != null) {
            Fx.kill(s.level, s.slashTag);
        }
    }

    private static Vec3 center(ServerPlayer p) {
        return new Vec3(p.getX(), p.getY() + 1.0, p.getZ());
    }

    /** The pulled-back axe head: up, to the right and slightly behind the player. */
    private static Vec3 axeHead(ServerPlayer p) {
        Vec3 f = p.getLookAngle().normalize();
        Vec3 r = new Vec3(-f.z, 0.0, f.x);
        r = r.lengthSqr() < 1.0e-4 ? new Vec3(1.0, 0.0, 0.0) : r.normalize();
        Vec3 u = r.cross(f).normalize();
        return center(p).add(r.scale(0.7)).add(u.scale(1.0)).subtract(f.scale(0.2));
    }

    /** Direction pointing out from the pivot at the given angle (0 = straight ahead, + = toward upper right). */
    private static Vec3 outward(State s, double deg) {
        double a = Math.toRadians(deg);
        return s.f.scale(Math.cos(a)).add(s.d.scale(Math.sin(a)));
    }

    /** Direction the axe is moving at that angle (the swing goes from + toward -). */
    private static Vec3 heading(State s, double deg) {
        double a = Math.toRadians(deg);
        return s.f.scale(Math.sin(a)).subtract(s.d.scale(Math.cos(a)));
    }

    /** Returns true when this swing is finished. */
    private static boolean tick(ServerPlayer player, State s) {
        ServerLevel level = s.level;
        s.age++;

        // ===== 1. pull back =====
        if (s.age <= WINDUP_TICKS) {
            // held in place while the axe is pulled back
            Vec3 m = player.getDeltaMovement();
            player.setDeltaMovement(0.0, m.y, 0.0);
            player.hurtMarked = true;

            Vec3 head = axeHead(player);
            ThreadLocalRandom rng = ThreadLocalRandom.current();

            // a few small red sparks near the axe head
            level.sendParticles(RED, head.x, head.y, head.z, 2, 0.25, 0.25, 0.25, 0.0);
            if (s.age >= GLOW_FROM - 2 && s.age % 2 == 0) {
                fragment(level, head.add(Fx.randomDirection(rng).scale(0.5)), rng, 0.55, 0.35);
            }

            // the glow: appears briefly just before the swing
            if (s.age == GLOW_FROM) {
                s.glowTag = Fx.newTag("axe_glow");
                Fx.summon(level, s.glowTag, "red_glow", head,
                        Fx.tf(Fx.NO_ROTATION, GLOW_SIZE * 0.4, GLOW_SIZE * 0.4, GLOW_SIZE * 0.4, Vec3.ZERO), true, true);
                Fx.animateLater(level, 1, s.glowTag, 3,
                        Fx.tf(Fx.NO_ROTATION, GLOW_SIZE, GLOW_SIZE, GLOW_SIZE, Vec3.ZERO));
            }
            if (s.glowTag != null) {
                Fx.teleport(level, s.glowTag, head);
            }

            if (s.age == WINDUP_TICKS) {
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
                s.pivot = center(player);
            }
            return false;
        }

        // ===== 2 + 3. the swing, its afterimage, and the hits =====
        int k = s.age - WINDUP_TICKS - 1;
        double per = (2.0 * ARC_DEGREES) / SWING_TICKS;
        double a0 = ARC_DEGREES - per * k;
        double a1 = a0 - per;
        Vec3 o = center(player);
        ThreadLocalRandom rng = ThreadLocalRandom.current();

        if (k == 0) {
            // the glow ends as the swing starts
            if (s.glowTag != null) {
                Fx.animateLater(level, 1, s.glowTag, 2,
                        Fx.tf(Fx.NO_ROTATION, GLOW_SIZE * 1.3, GLOW_SIZE * 1.3, GLOW_SIZE * 1.3, Vec3.ZERO));
                Fx.killLater(level, 3, s.glowTag);
            }
            s.slashTag = Fx.newTag("axe_slash");
            s.slashQ = slashRotation(s, a0, null);
        }

        // The slash is drawn in section by section while the axe comes down: the tail (the part where the swing
        // started, upper right) shows up first and every tick the next piece is added behind the axe, until the
        // head (lower left) is there. By the last tick of the swing all sections are on screen.
        int wanted = (int) Math.ceil((k + 1) * (double) SLASH_SECTIONS / SWING_TICKS);
        while (s.sections < wanted) {
            String own = s.slashTag + "_" + s.sections;
            Fx.summon(level, List.of(s.slashTag, own), "red_slash_" + s.sections, s.pivot,
                    slashTransform(s, a0, s.slashQ, SECTION_POP), false, false);
            s.sections++;
        }

        // all the sections that are out follow the axe together (and the new ones grow to full size)
        s.slashQ = slashRotation(s, a1, s.slashQ);
        Fx.animateAllLater(level, 1, s.slashTag, 1, slashTransform(s, a1, s.slashQ, 1.0));
        if (k == SWING_TICKS - 1) {
            // after the swing the slash shrinks and goes out in the same order it appeared: tail first
            double[] qEnd = s.slashQ;
            Fx.animateAllLater(level, 3, s.slashTag, 3, slashTransform(s, a1, qEnd, 0.3));
            for (int i = 0; i < SLASH_SECTIONS; i++) {
                Fx.killLater(level, 4 + i / 2, s.slashTag + "_" + i);
            }
        }

        // afterimage: smaller streaks left behind the slash, each fading on its own
        afterimage(level, s, a0 + 14.0, REACH - 0.7, AFTERIMAGE_LENGTH);
        afterimage(level, s, a0 + 22.0, REACH - 1.7, AFTERIMAGE_LENGTH * 0.75);
        // and a few scattered red fragments
        for (int i = 0; i < 2; i++) {
            Vec3 at = s.pivot.add(outward(s, a0 + rng.nextDouble(0.0, 16.0)).scale(REACH - rng.nextDouble(0.0, 1.5)));
            fragment(level, at, rng, 0.9, 0.6);
        }
        Vec3 tip = s.pivot.add(outward(s, a0).scale(REACH));
        level.sendParticles(ParticleTypes.CRIT, tip.x, tip.y, tip.z, 2, 0.1, 0.1, 0.1, 0.1);
        level.sendParticles(RED, tip.x, tip.y, tip.z, 3, 0.2, 0.2, 0.2, 0.0);

        damage(player, level, s, o, a0, a1);
        return k >= SWING_TICKS - 1;
    }

    // ---------------------------------------------------------------- pictures

    /**
     * Orientation of the crescent when the axe is at the given angle: the curve bulges outward along the
     * swing, its thick end leads, and the picture lies in the swing's plane.
     */
    private static double[] slashRotation(State s, double deg, double[] prev) {
        Vec3 u = outward(s, deg);
        Vec3 down = heading(s, deg).scale(-1.0);       // the picture's "down"
        Vec3 normal = down.cross(u);
        return Fx.sameSide(prev, Fx.frame(u, normal, down));
    }

    private static String slashTransform(State s, double deg, double[] q, double sizeFactor) {
        // the picture's centre sits so that its outer edge is REACH blocks from the pivot
        double offset = REACH - SLASH_WIDTH * sizeFactor * 0.5;
        Vec3 t = outward(s, deg).scale(offset);
        return Fx.tf(q, SLASH_WIDTH * sizeFactor, 1.0, SLASH_DEPTH * sizeFactor, t);
    }

    /** A streak of red energy hanging behind the slash that slides back, shrinks and goes. */
    private static void afterimage(ServerLevel level, State s, double deg, double radius, double length) {
        Vec3 along = heading(s, deg);
        Vec3 c0 = along.scale(-1.0);                    // the streak's body trails behind the axe
        Vec3 c1 = s.n;
        Vec3 c2 = c0.cross(c1);
        double[] q = Fx.frame(c0, c1, c2);
        double width = length * 27.0 / 64.0;
        Vec3 at = s.pivot.add(outward(s, deg).scale(radius));
        String tag = Fx.newTag("axe_after");
        Fx.summon(level, tag, "red_afterimage", at, Fx.tf(q, length, 1.0, width, Vec3.ZERO), false, false);
        Fx.animateLater(level, 1, tag, 6, Fx.tf(q, length * 0.25, 1.0, width * 0.4, along.scale(-1.2)));
        Fx.killLater(level, 8, tag);
    }

    /** A cluster of red fragments (always facing the camera) that drifts, shrinks and goes. */
    private static void fragment(ServerLevel level, Vec3 at, ThreadLocalRandom rng, double size, double endSize) {
        Vec3 drift = Fx.randomDirection(rng).scale(0.6).add(0.0, 0.3, 0.0);
        String tag = Fx.newTag("axe_frag");
        Fx.summon(level, tag, "red_particles", at, Fx.tf(Fx.NO_ROTATION, size, size, size, Vec3.ZERO), true, false);
        Fx.animateLater(level, 1, tag, 8, Fx.tf(Fx.NO_ROTATION, size * 0.2, size * 0.2, size * 0.2, drift));
        Fx.killLater(level, 10, tag);
    }

    /** A quick red burst on something the swing cut. */
    private static void impact(ServerLevel level, Vec3 at) {
        String tag = Fx.newTag("axe_hit");
        Fx.summon(level, tag, "red_impact", at, Fx.tf(Fx.NO_ROTATION, 0.7, 0.7, 0.7, Vec3.ZERO), true, false);
        Fx.animateLater(level, 1, tag, 3, Fx.tf(Fx.NO_ROTATION, 2.0, 2.0, 2.0, Vec3.ZERO));
        Fx.killLater(level, 5, tag);
    }

    // ---------------------------------------------------------------- damage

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
            Vec3 mid = new Vec3(e.getX(), e.getY() + e.getBbHeight() * 0.5, e.getZ());
            impact(level, mid);
            level.sendParticles(RED, mid.x, mid.y, mid.z, 10, 0.3, 0.4, 0.3, 0.0);
            level.sendParticles(ParticleTypes.CRIT, mid.x, mid.y, mid.z, 8, 0.3, 0.4, 0.3, 0.3);
        }
    }
}
