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
import java.util.concurrent.ThreadLocalRandom;

/**
 * "Crimson Cleave": the Shadow Battle Axe's ability, with 3D pixel-art effects (see Fx):
 *
 *  1. pull back   the axe is pulled back and held in place; a short red glow (red_glow) flashes at the
 *                 axe head with a few red sparks - brief, not constant
 *  2. swing       the axe sweeps along its real diagonal path, from upper right to lower left, and a big red
 *                 slash is built behind it out of many separate sprites (crescents, shards, fragments, specks),
 *                 spawned one after another along the path and fading away independently. That effect lives in
 *                 {@link SegmentedSlash}; this class only tells it where the swing is and when each tick happens
 *  3. hit         a red impact burst (red_impact) on everything the swing cuts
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
    private static final float DAMAGE = 15.0f;         // 7.5 hearts (everything the swing cuts)
    private static final double KNOCKBACK = 0.5;
    private static final double KNOCKUP = 0.25;

    // ---- effects ----
    private static final int GLOW_FROM = 5;            // the glow appears at this windup tick (brief)
    private static final double GLOW_SIZE = 1.7;       // blocks across at its biggest

    private static final DustParticleOptions RED = new DustParticleOptions(0xE01010, 1.3f);

    private static final class State {
        ServerLevel level;
        int age = 0;
        Vec3 f, r, u, d, n;                  // swing frame: forward, right, up, diagonal (up-right), plane normal
        Vec3 pivot;                          // where the swing is centred
        String glowTag;
        SegmentedSlash.Session slash;        // the segmented slash of this swing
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
        if (s.slash != null) {
            s.slash.cancel();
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

            // sound: heavy metal dragged back, then a red heat building in the blade
            if (s.age == 1) {
                Sfx.play(level, "item.axe.scrape", head, 1.2f, 0.6f);
                Sfx.play(level, "item.armor.equip_iron", head, 1.0f, 0.7f);
            }
            if (s.age == GLOW_FROM) {
                Sfx.play(level, "item.firecharge.use", head, 1.0f, 0.6f);
                Sfx.play(level, "block.respawn_anchor.charge", head, 0.9f, 1.4f);
                Sfx.play(level, "entity.blaze.ambient", head, 0.7f, 0.5f);
            }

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

        // ===== 2 + 3. the swing (segmented slash) and the hits =====
        int k = s.age - WINDUP_TICKS - 1;
        double per = (2.0 * ARC_DEGREES) / SWING_TICKS;
        double a0 = ARC_DEGREES - per * k;
        double a1 = a0 - per;
        Vec3 o = center(player);

        if (k == 0) {
            // the glow ends as the swing starts
            if (s.glowTag != null) {
                Fx.animateLater(level, 1, s.glowTag, 2,
                        Fx.tf(Fx.NO_ROTATION, GLOW_SIZE * 1.3, GLOW_SIZE * 1.3, GLOW_SIZE * 1.3, Vec3.ZERO));
                Fx.killLater(level, 3, s.glowTag);
            }
            // sound: the powerful diagonal cut - a deep whoosh, a hard strike and a ringing metal edge
            Vec3 start = s.pivot.add(outward(s, ARC_DEGREES).scale(REACH * 0.6));
            Sfx.play(level, "entity.player.attack.sweep", start, 1.5f, 0.5f);
            Sfx.play(level, "entity.ender_dragon.flap", start, 1.0f, 0.6f);
            Sfx.play(level, "entity.player.attack.strong", start, 1.3f, 0.7f);
            Sfx.later(level, 2, "block.grindstone.use", s.pivot.add(outward(s, 0.0).scale(REACH * 0.6)), 0.7f, 1.7f);
            Sfx.later(level, 4, "item.trident.riptide_1", s.pivot.add(outward(s, -ARC_DEGREES).scale(REACH * 0.6)), 0.8f, 1.5f);
            s.slash = new SegmentedSlash.Session(level,
                    new SegmentedSlash.Swing(s.pivot, s.f, s.d, s.n, REACH, ARC_DEGREES, SWING_TICKS));
        }

        // the slash pieces for this stretch of the arc appear (each fades on its own afterwards)
        s.slash.tick(k);

        Vec3 tip = s.pivot.add(outward(s, a0).scale(REACH));
        level.sendParticles(ParticleTypes.CRIT, tip.x, tip.y, tip.z, 2, 0.1, 0.1, 0.1, 0.1);

        damage(player, level, s, o, a0, a1);
        return k >= SWING_TICKS - 1;
    }

    // ---------------------------------------------------------------- pictures (windup glow, sparks, hit burst)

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
        DamageSource source = level.damageSources().indirectMagic(player, player);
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
            Sfx.play(level, "entity.player.attack.crit", e.position(), 1.3f, 0.8f);
            Sfx.play(level, "entity.player.attack.strong", e.position(), 1.1f, 0.7f);
            Sfx.play(level, "block.anvil.land", e.position(), 0.5f, 1.6f);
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
