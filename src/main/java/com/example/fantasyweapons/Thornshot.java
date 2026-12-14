package com.example.fantasyweapons;

import net.fabricmc.fabric.api.event.lifecycle.v1.ServerTickEvents;
import net.minecraft.core.BlockPos;
import net.minecraft.core.particles.ParticleTypes;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.sounds.SoundEvents;
import net.minecraft.sounds.SoundSource;
import net.minecraft.world.damagesource.DamageSource;
import net.minecraft.world.InteractionHand;
import net.minecraft.world.entity.HumanoidArm;
import net.minecraft.world.entity.LivingEntity;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.phys.AABB;
import net.minecraft.world.phys.Vec3;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.Iterator;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.ThreadLocalRandom;

/**
 * "Thornshot": the Vine Bow's ability, with 3D pixel-art effects (see Fx):
 *
 *  0. the arrow    the bow model itself shows the string pulled back with a green energy arrow nocked on it that gets
 *                  brighter as you draw (vine_bow_pulling_0..2, see tools/generate_weapons.py). Every effect below sits
 *                  at the bow in the player's hand (see bowAnchor), and the shot leaves from that arrow
 *  1. charging   two green rings spin around the bow in opposite directions, getting bigger as you draw,
 *                with leaf and sparkle fragments appearing now and then
 *  2. gathering  a swirl spins at the arrowhead and green streaks fly in and are absorbed into the arrow
 *  3. release    a quick star-shaped burst, leaves fly outward, the rings disappear
 *  4. flight     a green energy arrow flies along the shot and sheds streaks that shrink away behind it
 *
 * Tuning numbers are at the top.
 */
public final class Thornshot {
    // ---- shot ----
    private static final double SPEED = 3.0;           // blocks per tick (a fully drawn vanilla arrow is about 3)
    private static final int MAX_TICKS = 20;           // 60 blocks of range
    private static final float DAMAGE = 15.0f;         // 7.5 hearts (the first enemy hit, up to 60 blocks away)
    private static final double HIT_RADIUS = 0.4;

    // ---- charging effects ----
    private static final double RING_A_SIZE = 2.6;     // blocks across, fully charged
    private static final double RING_B_SIZE = 1.6;
    private static final double SWIRL_SIZE = 1.3;
    private static final double RING_A_SPIN = 24.0;    // degrees per 2 ticks (one way)
    private static final double RING_B_SPIN = -52.0;   // faster, the other way
    private static final double SWIRL_SPIN = 40.0;
    private static final int CHARGE_FULL_TICKS = 20;   // matches VineBowItem.CHARGE_TICKS

    // ---- arrow ----
    private static final double ARROW_LENGTH = 3.0;    // length of the energy arrow in blocks
    private static final int CONVERGE_TICKS = 4;       // the shot leaves the bow and slides onto the crosshair line in this time

    // ---- where the bow is (relative to the eyes), so the effects sit on the bow and the shot leaves from it ----
    private static final double BOW_FORWARD = 0.85;    // blocks in front of the eyes
    private static final double BOW_SIDE = 0.36;       // blocks toward the hand holding the bow
    private static final double BOW_DOWN = 0.34;       // blocks below the eyes
    private static final double TIP_FORWARD = 0.8;     // the nocked arrow's tip is this far in front of the bow

    private static final class Charge {
        ServerLevel level;
        String ringA, ringB, swirl;
        double angA, angB, angS;
        double[] qA, qB, qS;
        int age = 0;
        int lastSeen = 0;
    }

    private static final class Bolt {
        ServerLevel level;
        UUID owner;
        Vec3 pos;
        Vec3 dir;
        String tag;
        int age = 0;
        Vec3 origin;               // where the real path starts (hits are worked out along it)
        Vec3 bowTip;               // where the shown arrow starts: the tip of the arrow nocked in the bow
    }

    private static final Map<UUID, Charge> CHARGES = new HashMap<>();
    private static final List<Bolt> BOLTS = new ArrayList<>();

    private Thornshot() {
    }

    public static void init() {
        Fx.init();
        ServerTickEvents.END_SERVER_TICK.register(server -> {
            // a charge that is no longer being fed (the player let go early) is cleaned up
            Iterator<Map.Entry<UUID, Charge>> ci = CHARGES.entrySet().iterator();
            while (ci.hasNext()) {
                Charge c = ci.next().getValue();
                if (Fx.now() - c.lastSeen > 2) {
                    removeRings(c);
                    ci.remove();
                }
            }
            Iterator<Bolt> it = BOLTS.iterator();
            while (it.hasNext()) {
                if (tick(it.next())) {
                    it.remove();
                }
            }
        });
    }

    /** The player's right, level with the ground (right-hand view, not mirrored). */
    private static Vec3 rightOf(Vec3 f) {
        Vec3 r = new Vec3(-f.z, 0.0, f.x);
        return r.lengthSqr() < 1.0e-4 ? new Vec3(1.0, 0.0, 0.0) : r.normalize();
    }

    /** +1 if the bow is held in the player's right hand, -1 for the left hand. */
    private static double handSign(ServerPlayer player) {
        boolean mainHand = player.getUsedItemHand() == InteractionHand.MAIN_HAND;
        boolean rightArm = player.getMainArm() == HumanoidArm.RIGHT;
        return mainHand == rightArm ? 1.0 : -1.0;
    }

    /** Where the bow is: in front of the eyes, a little to the side of the hand holding it and below eye level. */
    private static Vec3 bowAnchor(ServerPlayer player) {
        Vec3 f = player.getLookAngle().normalize();
        Vec3 r = rightOf(f);
        Vec3 u = r.cross(f).normalize();
        return player.getEyePosition()
                .add(f.scale(BOW_FORWARD))
                .add(r.scale(BOW_SIDE * handSign(player)))
                .subtract(u.scale(BOW_DOWN));
    }

    /** The tip of the arrow nocked in the bow. */
    private static Vec3 arrowTip(ServerPlayer player) {
        return bowAnchor(player).add(player.getLookAngle().normalize().scale(TIP_FORWARD));
    }

    private static void removeRings(Charge c) {
        Fx.kill(c.level, c.ringA);
        Fx.kill(c.level, c.ringB);
        Fx.kill(c.level, c.swirl);
    }

    // ================================================================= 1 + 2: charging and gathering

    /** Called every tick while the bow is being drawn. */
    public static void charge(ServerPlayer player, int chargedTicks) {
        ServerLevel level = (ServerLevel) player.level();
        Vec3 f = player.getLookAngle().normalize();
        Vec3 center = bowAnchor(player).add(f.scale(0.3));
        Vec3 head = arrowTip(player);
        double p = Math.min(1.0, chargedTicks / (double) CHARGE_FULL_TICKS);
        ThreadLocalRandom rng = ThreadLocalRandom.current();

        Charge c = CHARGES.get(player.getUUID());
        if (c == null) {
            c = new Charge();
            c.level = level;
            c.ringA = Fx.newTag("bow_ring_a");
            c.ringB = Fx.newTag("bow_ring_b");
            c.swirl = Fx.newTag("bow_swirl");
            c.qA = Fx.ringRotation(f, 0.0);
            c.qB = Fx.ringRotation(f, 0.0);
            c.qS = Fx.ringRotation(f, 0.0);
            Fx.summon(level, c.ringA, "green_ring_a", center,
                    Fx.tf(c.qA, RING_A_SIZE * 0.35, 1.0, RING_A_SIZE * 0.35, Vec3.ZERO), false, true);
            Fx.summon(level, c.ringB, "green_ring_b", center,
                    Fx.tf(c.qB, RING_B_SIZE * 0.35, 1.0, RING_B_SIZE * 0.35, Vec3.ZERO), false, true);
            Fx.summon(level, c.swirl, "green_swirl", head,
                    Fx.tf(c.qS, SWIRL_SIZE * 0.5, 1.0, SWIRL_SIZE * 0.5, Vec3.ZERO), false, true);
            CHARGES.put(player.getUUID(), c);
        }
        c.lastSeen = Fx.now();
        c.age++;

        // sound: the string creaks as it is drawn, nature energy gathers - leaves rustling, soft chimes rising with the charge
        if (c.age == 1) {
            Sfx.play(level, "item.crossbow.loading_start", head, 1.0f, 0.9f);
            Sfx.later(level, 2, "block.azalea_leaves.step", center, 1.0f, 0.8f);
        }
        if (c.age % 4 == 0) {
            Sfx.play(level, "block.amethyst_block.chime", head, 0.8f, 0.8f + 0.9f * (float) p);
        }
        if (c.age % 5 == 3) {
            Sfx.play(level, "block.vine.step", center, 0.8f, 1.0f);
        }
        if (c.age == 12) {
            Sfx.play(level, "item.crossbow.loading_middle", head, 0.9f, 1.0f);
        }

        // the rings and the swirl follow the bow every tick
        Fx.teleport(level, c.ringA, center);
        Fx.teleport(level, c.ringB, center);
        Fx.teleport(level, c.swirl, head);

        // every 2 ticks: spin (opposite ways, different speeds) and grow with the charge
        if (c.age % 2 == 0) {
            c.angA += Math.toRadians(RING_A_SPIN);
            c.angB += Math.toRadians(RING_B_SPIN);
            c.angS += Math.toRadians(SWIRL_SPIN);
            c.qA = Fx.sameSide(c.qA, Fx.ringRotation(f, c.angA));
            c.qB = Fx.sameSide(c.qB, Fx.ringRotation(f, c.angB));
            c.qS = Fx.sameSide(c.qS, Fx.ringRotation(f, c.angS));
            double grow = 0.35 + 0.65 * p;
            double swirlGrow = 0.5 + 0.5 * p;
            Fx.animate(level, c.ringA, 2,
                    Fx.tf(c.qA, RING_A_SIZE * grow, 1.0, RING_A_SIZE * grow, Vec3.ZERO));
            Fx.animate(level, c.ringB, 2,
                    Fx.tf(c.qB, RING_B_SIZE * grow, 1.0, RING_B_SIZE * grow, Vec3.ZERO));
            Fx.animate(level, c.swirl, 2,
                    Fx.tf(c.qS, SWIRL_SIZE * swirlGrow, 1.0, SWIRL_SIZE * swirlGrow, Vec3.ZERO));

            // energy streaks fly in and are absorbed into the arrow (more of them as you draw)
            int streaks = p > 0.5 ? 2 : 1;
            for (int i = 0; i < streaks; i++) {
                streak(level, head, rng);
            }
        }

        // leaf and sparkle fragments appear around the bow now and then
        if (c.age % 4 == 0 || (p > 0.6 && c.age % 4 == 2)) {
            fragment(level, center, rng, rng.nextBoolean() ? "green_leaf" : "green_sparkle");
        }

        // a few small particles on top of the pictures
        level.sendParticles(ParticleTypes.HAPPY_VILLAGER, center.x, center.y, center.z, 1, 0.5, 0.5, 0.5, 0.0);
    }

    /** One green streak that starts a little way off and is pulled into the arrowhead. */
    private static void streak(ServerLevel level, Vec3 target, ThreadLocalRandom rng) {
        Vec3 away = Fx.randomDirection(rng);
        double dist = 1.9;
        Vec3 start = target.add(away.scale(dist));
        Vec3 dir = away.scale(-1.0);
        double len = 1.1;
        double[] q = Fx.arrowRotation(dir);
        String tag = Fx.newTag("bow_streak");
        Fx.summon(level, tag, "green_arrow", start, Fx.tf(q, len, len / 6.5, len / 6.5, Vec3.ZERO), false, false);
        Fx.later(level, 1, String.format(java.util.Locale.ROOT,
                "data merge entity @e[tag=%s,limit=1] {start_interpolation:0,interpolation_duration:5,%s}",
                tag, Fx.tf(q, len * 0.3, len / 20.0, len / 20.0, dir.scale(dist))));
        Fx.later(level, 7, "kill @e[tag=" + tag + "]");
    }

    /** A leaf or sparkle that pops up near the bow, drifts, shrinks and goes. */
    private static void fragment(ServerLevel level, Vec3 center, ThreadLocalRandom rng, String model) {
        Vec3 at = center.add(Fx.randomDirection(rng).scale(rng.nextDouble(0.6, 1.4)));
        Vec3 drift = Fx.randomDirection(rng).scale(0.5).add(0.0, 0.3, 0.0);
        double size = model.equals("green_leaf") ? 0.55 : 0.4;
        String tag = Fx.newTag("bow_frag");
        Fx.summon(level, tag, model, at, Fx.tf(Fx.NO_ROTATION, size, size, size, Vec3.ZERO), true, false);
        Fx.later(level, 1, String.format(java.util.Locale.ROOT,
                "data merge entity @e[tag=%s,limit=1] {start_interpolation:0,interpolation_duration:10,%s}",
                tag, Fx.tf(Fx.NO_ROTATION, size * 0.2, size * 0.2, size * 0.2, drift)));
        Fx.later(level, 12, "kill @e[tag=" + tag + "]");
    }

    // ================================================================= 3: release

    /** Releases the energy arrow. */
    public static void fire(ServerPlayer player) {
        ServerLevel level = (ServerLevel) player.level();
        Vec3 dir = player.getLookAngle().normalize();
        ThreadLocalRandom rng = ThreadLocalRandom.current();
        Vec3 burstAt = arrowTip(player);

        // the rings disappear
        Charge c = CHARGES.remove(player.getUUID());
        if (c != null) {
            removeRings(c);
        }

        // quick star-shaped burst at the bow
        String burst = Fx.newTag("bow_burst");
        Fx.summon(level, burst, "green_burst", burstAt,
                Fx.tf(Fx.NO_ROTATION, 0.6, 0.6, 0.6, Vec3.ZERO), true, false);
        Fx.later(level, 1, String.format(java.util.Locale.ROOT,
                "data merge entity @e[tag=%s,limit=1] {start_interpolation:0,interpolation_duration:3,%s}",
                burst, Fx.tf(Fx.NO_ROTATION, 2.8, 2.8, 2.8, Vec3.ZERO)));
        Fx.later(level, 5, "kill @e[tag=" + burst + "]");

        // leaves and sparks spread outward
        for (int i = 0; i < 8; i++) {
            Vec3 out = Fx.randomDirection(rng);
            String tag = Fx.newTag("bow_spray");
            Fx.summon(level, tag, i % 3 == 0 ? "green_sparkle" : "green_leaf", burstAt,
                    Fx.tf(Fx.NO_ROTATION, 0.5, 0.5, 0.5, Vec3.ZERO), true, false);
            Fx.later(level, 1, String.format(java.util.Locale.ROOT,
                    "data merge entity @e[tag=%s,limit=1] {start_interpolation:0,interpolation_duration:6,%s}",
                    tag, Fx.tf(Fx.NO_ROTATION, 0.1, 0.1, 0.1, out.scale(rng.nextDouble(1.2, 2.2)))));
            Fx.later(level, 8, "kill @e[tag=" + tag + "]");
        }
        level.sendParticles(ParticleTypes.HAPPY_VILLAGER, burstAt.x, burstAt.y, burstAt.z, 20, 0.3, 0.3, 0.3, 0.3);
        level.sendParticles(ParticleTypes.COMPOSTER, burstAt.x, burstAt.y, burstAt.z, 12, 0.3, 0.3, 0.3, 0.2);

        // the shot
        Bolt b = new Bolt();
        b.level = level;
        b.owner = player.getUUID();
        b.dir = dir;
        b.tag = Fx.newTag("bow_arrow");
        b.pos = player.getEyePosition().add(dir.scale(1.2)).add(0.0, -0.2, 0.0);   // the real path (hits are worked out here)
        b.origin = b.pos;
        b.bowTip = arrowTip(player);       // the arrow you see starts exactly where the nocked arrow was
        BOLTS.add(b);

        // the energy arrow appears in the bow, tip first, and then slides out along the shot (see tick)
        Vec3 spawn = b.bowTip.subtract(dir.scale(ARROW_LENGTH * 0.5));
        Fx.summon(level, b.tag, "green_arrow", spawn,
                Fx.tf(Fx.arrowRotation(dir), ARROW_LENGTH, ARROW_LENGTH / 6.5, ARROW_LENGTH / 6.5, Vec3.ZERO), false, false);

        level.playSound(null, player.getX(), player.getY(), player.getZ(),
                SoundEvents.ARROW_SHOOT, SoundSource.PLAYERS, 1.0f, 1.0f);
        // the release: a sharp bowstring snap, a burst of leaves and a bright magical ring
        Sfx.play(level, "item.crossbow.shoot", burstAt, 1.2f, 1.1f);
        Sfx.play(level, "block.grass.break", burstAt, 1.2f, 1.2f);
        Sfx.play(level, "block.cherry_leaves.break", burstAt, 1.0f, 1.3f);
        Sfx.later(level, 1, "block.amethyst_cluster.break", burstAt, 0.9f, 1.4f);
    }

    // ================================================================= 4: flight and trail

    /** Returns true when this arrow is finished. */
    private static boolean tick(Bolt b) {
        Player owner = b.level.getPlayerByUUID(b.owner);
        if (owner == null || !owner.isAlive()) {
            finish(b);
            return true;
        }

        // one tick after spawning the arrow slides from the bow onto the shot's path (a few ticks), then glides the
        // rest of the way (the client animates both). Translations are measured from where the arrow spawned: its tip
        // ends up where the real shot is at that moment (the real shot moves SPEED blocks every tick)
        if (b.age == 1) {
            Vec3 toPath = b.origin.add(b.dir.scale(SPEED * (2 + CONVERGE_TICKS))).subtract(b.bowTip);
            Vec3 heading = toPath.lengthSqr() < 1.0e-6 ? b.dir : toPath.normalize();
            Fx.animate(b.level, b.tag, CONVERGE_TICKS,
                    Fx.tf(Fx.arrowRotation(heading), ARROW_LENGTH, ARROW_LENGTH / 6.5, ARROW_LENGTH / 6.5, toPath));
        }
        if (b.age == 1 + CONVERGE_TICKS) {
            Vec3 toEnd = b.origin.add(b.dir.scale(SPEED * (MAX_TICKS + 1))).subtract(b.bowTip);
            Fx.animate(b.level, b.tag, MAX_TICKS - 1 - CONVERGE_TICKS,
                    Fx.tf(Fx.arrowRotation(b.dir), ARROW_LENGTH, ARROW_LENGTH / 6.5, ARROW_LENGTH / 6.5, toEnd));
        }

        // fly in half-block steps so it cannot skip through walls or thin enemies
        int steps = (int) Math.round(SPEED / 0.5);
        for (int i = 0; i < steps; i++) {
            Vec3 next = b.pos.add(b.dir.scale(0.5));
            if (isSolid(b, next)) {
                puff(b, b.pos);
                finish(b);
                return true;
            }
            b.pos = next;

            if (i % 2 == 0) {
                b.level.sendParticles(ParticleTypes.HAPPY_VILLAGER, b.pos.x, b.pos.y, b.pos.z, 1, 0.08, 0.08, 0.08, 0.0);
            }
            if (i % 3 == 0) {
                b.level.sendParticles(ParticleTypes.COMPOSTER, b.pos.x, b.pos.y, b.pos.z, 1, 0.12, 0.12, 0.12, 0.0);
            }

            LivingEntity hit = firstEntity(b, owner);
            if (hit != null) {
                DamageSource source = b.level.damageSources().indirectMagic(owner, owner);
                hit.hurtServer(b.level, source, DAMAGE);
                Sfx.play(b.level, "entity.arrow.hit_player", b.pos, 1.0f, 1.2f);
                Sfx.play(b.level, "entity.player.attack.crit", b.pos, 0.9f, 1.3f);
                puff(b, b.pos);
                finish(b);
                return true;
            }
        }

        // sound: a leafy rustle and a faint glassy whistle follow the arrow
        if (b.age % 3 == 0) {
            Sfx.play(b.level, "block.azalea_leaves.hit", b.pos, 0.7f, 1.4f);
        }
        if (b.age % 4 == 1) {
            Sfx.play(b.level, "block.amethyst_block.chime", b.pos, 0.5f, 1.6f);
        }

        // trail: short streaks left hanging along the path that shrink away
        if (b.age % 2 == 0) {
            trailStreak(b);
        }

        b.age++;
        if (b.age >= MAX_TICKS) {
            puff(b, b.pos);
            finish(b);
            return true;
        }
        return false;
    }

    /** Removes the arrow picture; the trail streaks already left behind finish shrinking by themselves. */
    private static void finish(Bolt b) {
        Fx.kill(b.level, b.tag);
    }

    private static void trailStreak(Bolt b) {
        double len = 1.8;
        double[] q = Fx.arrowRotation(b.dir);
        Vec3 at = b.pos.subtract(b.dir.scale(len * 0.5 + 0.5));
        String tag = Fx.newTag("bow_trail");
        Fx.summon(b.level, tag, "green_arrow", at,
                Fx.tf(q, len, len / 8.0, len / 8.0, Vec3.ZERO), false, false);
        Fx.later(b.level, 1, String.format(java.util.Locale.ROOT,
                "data merge entity @e[tag=%s,limit=1] {start_interpolation:0,interpolation_duration:6,%s}",
                tag, Fx.tf(q, len * 0.2, len / 40.0, len / 40.0, Vec3.ZERO)));
        Fx.later(b.level, 8, "kill @e[tag=" + tag + "]");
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

    private static void puff(Bolt b, Vec3 p) {
        // the energy bursts into leaves
        Sfx.play(b.level, "block.azalea_leaves.break", p, 1.1f, 1.0f);
        Sfx.play(b.level, "block.moss.break", p, 1.0f, 1.2f);
        Sfx.play(b.level, "entity.arrow.hit", p, 0.8f, 1.3f);
        b.level.sendParticles(ParticleTypes.HAPPY_VILLAGER, p.x, p.y, p.z, 20, 0.35, 0.35, 0.35, 0.1);
        b.level.sendParticles(ParticleTypes.COMPOSTER, p.x, p.y, p.z, 15, 0.3, 0.3, 0.3, 0.05);
    }
}
