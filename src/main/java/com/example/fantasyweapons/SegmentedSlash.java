package com.example.fantasyweapons;

import net.minecraft.core.particles.DustParticleOptions;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.phys.Vec3;

import java.util.ArrayList;
import java.util.List;
import java.util.Random;

/**
 * Segmented red slash: ONE big diagonal slash built from many separate sprites (cut from the red slash sheet by
 * tools/generate_axe_slash.py, see SlashSprites) instead of one continuous picture.
 *
 * It is an independent effect: it does not know anything about the axe, damage or cooldowns. Whoever swings creates a
 * {@link Session} with the swing's geometry and calls {@link Session#tick(int)} once per swing tick (0, 1, 2 ...).
 * Every tick spawns the pieces that belong to the stretch of the arc the axe has just crossed, so the slash is built
 * one piece after another along the real swing path, like something travelling through the air:
 *
 *   large crescents   the main body of the slash, laid along the arc and turned to follow the swing direction
 *   medium shards     broken sections and extensions, thrown out around the body and pointing the way of the swing
 *   small fragments   secondary debris around the slash
 *   tiny particles    the last fading specks
 *
 * Each piece is its own item_display. It grows in (large pieces), then fades away on its own a few ticks later by
 * shrinking away and drifting backwards - no piece waits for another one.
 *
 * The pieces are real 3D models (every pixel is a small block, see extrude() in tools/generate_axe_slash.py), so they
 * are scaled evenly on all three axes, and every piece is leaned toward the player by TILT_DEGREES so the player looks at
 * the face of the slash instead of at its edge.
 */
final class SegmentedSlash {
    // ---- tuning ----
    static final int LARGE_PIECES = 8;          // crescents in the main body
    static final int MEDIUM_PIECES = 16;
    static final int SMALL_PIECES = 22;
    static final int TINY_PIECES = 26;

    static final double LARGE_SCALE = 1.0;      // multiplies the picture size of every large crescent
    static final double MEDIUM_SCALE = 1.0;
    static final double SMALL_SCALE = 1.0;
    static final double TINY_SCALE = 1.0;

    static final int LARGE_LIFE = 9;            // ticks a piece lives after it appeared (0.45 s)
    static final int MEDIUM_LIFE = 8;
    static final int SMALL_LIFE = 8;
    static final int TINY_LIFE = 11;

    /** How far every piece leans toward the player (0 = lies exactly in the swing plane, where the player only sees its edge). */
    static final double TILT_DEGREES = 40.0;

    private static final DustParticleOptions SPARK = new DustParticleOptions(0xE01010, 1.0f);

    /** The geometry of a swing. Directions are unit vectors; the swing runs from +arcDegrees down to -arcDegrees. */
    record Swing(Vec3 pivot, Vec3 forward, Vec3 diagonal, Vec3 normal, double reach, double arcDegrees, int swingTicks) {
        /** Direction pointing out from the pivot at the given angle (0 = straight ahead, + = toward the diagonal). */
        Vec3 outward(double deg) {
            double a = Math.toRadians(deg);
            return forward.scale(Math.cos(a)).add(diagonal.scale(Math.sin(a)));
        }

        /** Direction the axe moves in at that angle. */
        Vec3 heading(double deg) {
            double a = Math.toRadians(deg);
            return forward.scale(Math.sin(a)).subtract(diagonal.scale(Math.cos(a)));
        }
    }

    private enum Kind {LARGE, MEDIUM, SMALL, TINY}

    /** One planned piece. Everything random is decided up front so the slash is the same for every viewer. */
    private static final class Piece {
        Kind kind;
        SlashSprites.Sprite sprite;
        double deg;          // where along the arc it appears
        double radial;       // offset in/out from the arc (blocks)
        double lateral;      // offset sideways out of the swing plane (blocks)
        double turn;         // extra turn of the picture (radians)
        double scale;
        int life;
    }

    static final class Session {
        private final ServerLevel level;
        private final Swing swing;
        private final String group = Fx.newTag("slash");
        private final List<List<Piece>> byTick = new ArrayList<>();
        private final Random rng = new Random();

        Session(ServerLevel level, Swing swing) {
            this.level = level;
            this.swing = swing;
            for (int i = 0; i < swing.swingTicks(); i++) {
                byTick.add(new ArrayList<>());
            }
            plan();
        }

        /** Spawns the pieces for swing tick k (0 = the first tick of the swing). Call once per tick. */
        void tick(int k) {
            if (k < 0 || k >= byTick.size()) {
                return;
            }
            for (Piece p : byTick.get(k)) {
                spawn(p);
            }
            // a few sparks right where the axe is
            double head = angleAt(k, 1.0);
            Vec3 tip = swing.pivot().add(swing.outward(head).scale(swing.reach()));
            level.sendParticles(SPARK, tip.x, tip.y, tip.z, 3, 0.2, 0.2, 0.2, 0.0);
        }

        /** Removes every piece still on screen (used if the swing is cut short). */
        void cancel() {
            Fx.kill(level, group);
        }

        // ------------------------------------------------------------ planning

        /** Angle of the axe at fraction f (0..1) of swing tick k. */
        private double angleAt(int k, double f) {
            double per = 2.0 * swing.arcDegrees() / swing.swingTicks();
            return swing.arcDegrees() - per * (k + f);
        }

        private void plan() {
            int ticks = swing.swingTicks();
            // large crescents: spread evenly along the arc, one after another. The first (the tail, where the swing
            // starts) are the broken-up looking ones, the last (near the axe) are the solid, bright ones.
            for (int i = 0; i < LARGE_PIECES; i++) {
                double t = (i + 0.5) / LARGE_PIECES;                 // 0..1 along the swing
                Piece p = piece(Kind.LARGE, SlashSprites.LARGE[largeSprite(t)], t, ticks);
                p.radial = -0.15 + rng.nextDouble() * 0.3;
                p.lateral = (rng.nextDouble() - 0.5) * 0.25;
                p.turn = Math.toRadians((rng.nextDouble() - 0.5) * 16.0);
                p.scale = (0.9 + 0.35 * t) * LARGE_SCALE * (0.92 + rng.nextDouble() * 0.16);
                p.life = LARGE_LIFE;
            }
            for (int i = 0; i < MEDIUM_PIECES; i++) {
                double t = (i + rng.nextDouble()) / MEDIUM_PIECES;
                SlashSprites.Sprite s = SlashSprites.MEDIUM[rng.nextInt(SlashSprites.MEDIUM.length)];
                Piece p = piece(Kind.MEDIUM, s, t, ticks);
                // broken sections sit on the inside and outside of the main body
                p.radial = (rng.nextBoolean() ? 1 : -1) * (0.35 + rng.nextDouble() * 0.9);
                p.lateral = (rng.nextDouble() - 0.5) * 0.7;
                p.turn = Math.toRadians((rng.nextDouble() - 0.5) * 50.0);
                p.scale = MEDIUM_SCALE * (0.8 + rng.nextDouble() * 0.5);
                p.life = MEDIUM_LIFE + rng.nextInt(3);
            }
            for (int i = 0; i < SMALL_PIECES; i++) {
                double t = (i + rng.nextDouble()) / SMALL_PIECES;
                SlashSprites.Sprite s = SlashSprites.SMALL[rng.nextInt(SlashSprites.SMALL.length)];
                Piece p = piece(Kind.SMALL, s, t, ticks);
                p.radial = (rng.nextDouble() - 0.5) * 2.6;
                p.lateral = (rng.nextDouble() - 0.5) * 1.0;
                p.turn = Math.toRadians((rng.nextDouble() - 0.5) * 80.0);
                p.scale = SMALL_SCALE * (0.8 + rng.nextDouble() * 0.5);
                p.life = SMALL_LIFE + rng.nextInt(3);
            }
            for (int i = 0; i < TINY_PIECES; i++) {
                double t = (i + rng.nextDouble()) / TINY_PIECES;
                SlashSprites.Sprite s = SlashSprites.TINY[rng.nextInt(SlashSprites.TINY.length)];
                Piece p = piece(Kind.TINY, s, t, ticks);
                p.radial = (rng.nextDouble() - 0.5) * 3.2;
                p.lateral = (rng.nextDouble() - 0.5) * 1.4;
                p.turn = rng.nextDouble() * Math.PI * 2.0;
                p.scale = TINY_SCALE * (0.7 + rng.nextDouble() * 0.7);
                p.life = TINY_LIFE + rng.nextInt(4);
            }
        }

        /** Which of the four crescent pictures to use at fraction t of the swing (the tail breaks up). */
        private int largeSprite(double t) {
            int n = SlashSprites.LARGE.length;
            // t = 0 (tail) -> the broken-up picture (last index), t = 1 (head) -> the whole picture (index 0)
            int idx = (int) Math.round((1.0 - t) * (n - 1) + (rng.nextDouble() - 0.5) * 0.9);
            return Math.max(0, Math.min(n - 1, idx));
        }

        /** Creates a piece that appears at fraction t (0..1) of the swing and files it under the tick it belongs to. */
        private Piece piece(Kind kind, SlashSprites.Sprite sprite, double t, int ticks) {
            double x = Math.min(0.999, Math.max(0.0, t)) * ticks;
            int k = (int) x;
            Piece p = new Piece();
            p.kind = kind;
            p.sprite = sprite;
            p.deg = angleAt(k, x - k);               // the arc stretch the axe crosses during this tick
            byTick.get(k).add(p);
            return p;
        }

        // ------------------------------------------------------------ spawning

        private void spawn(Piece p) {
            double size = p.sprite.size() * p.scale;               // blocks across
            Vec3 out = swing.outward(p.deg);
            Vec3 along = swing.heading(p.deg);
            // large crescents: the curved edge (the left side of the picture) sits on the arc; the others float around it
            double radius = p.kind == Kind.LARGE ? swing.reach() - size * 0.42 + p.radial : swing.reach() + p.radial;
            Vec3 at = swing.pivot().add(out.scale(radius)).add(swing.normal().scale(p.lateral));

            // the picture's right side points in toward the player, its down side points the way the axe is moving;
            // then it is turned by its own axis angle (so shards point along the swing) plus a little random turn
            Vec3 ex = out.scale(-1.0);
            double phi = p.sprite.axis() + p.turn;
            Vec3 x = ex.scale(Math.cos(phi)).add(along.scale(Math.sin(phi)));
            Vec3 z = ex.scale(-Math.sin(phi)).add(along.scale(Math.cos(phi)));
            Vec3 y = z.cross(x);
            // lean the piece toward the player: turn it around its own long axis (z) so its face looks toward the pivot
            double tilt = Math.toRadians(TILT_DEGREES);
            Vec3 tx = x.scale(Math.cos(tilt)).subtract(y.scale(Math.sin(tilt)));
            Vec3 ty = y.scale(Math.cos(tilt)).add(x.scale(Math.sin(tilt)));
            double[] q = Fx.frame(tx, ty, z);

            String own = Fx.newTag("slashp");
            double pop = p.kind == Kind.LARGE ? 0.55 : 1.0;
            Fx.summon(level, List.of(group, own), p.sprite.model(), at,
                    Fx.tf(q, size * pop, size * pop, size * pop, Vec3.ZERO), false, false);

            int life = Math.max(4, p.life);
            switch (p.kind) {
                case LARGE, MEDIUM -> {
                    if (p.kind == Kind.LARGE) {
                        Fx.animateLater(level, 1, own, 2, Fx.tf(q, size, size, size, Vec3.ZERO));        // grows in
                    }
                    // fades away on its own: shrinks and slides back along the path it came from
                    Vec3 back = along.scale(-0.9).add(out.scale(0.15));
                    Fx.animateLater(level, life - 3, own, 3, Fx.tf(q, size * 0.12, size * 0.12, size * 0.12, back));
                }
                case SMALL, TINY -> {
                    // debris drifts the whole time while it shrinks
                    Vec3 drift = along.scale(-0.7 - rng.nextDouble() * 0.6)
                            .add(out.scale((rng.nextDouble() - 0.3) * 0.8))
                            .add(swing.normal().scale((rng.nextDouble() - 0.5) * 0.6));
                    Fx.animateLater(level, 1, own, life - 1, Fx.tf(q, size * 0.15, size * 0.15, size * 0.15, drift));
                }
            }
            Fx.killLater(level, life, own);
        }
    }
}
