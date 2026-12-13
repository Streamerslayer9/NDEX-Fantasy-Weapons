package com.example.fantasyweapons;

import net.fabricmc.fabric.api.event.lifecycle.v1.ServerTickEvents;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.phys.Vec3;

import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.concurrent.ThreadLocalRandom;

/**
 * Helpers for the 3D pixel-art effects (Vine Bow and Shadow Battle Axe). Every effect is a vanilla item_display entity that
 * shows one of the models made by tools/generate_effects.py (assets/fantasy_weapons/items/green_*.json and red_*.json).
 * The display entities are created, moved, spun and removed with server commands, and a tiny scheduler
 * lets an effect say "kill this in 8 ticks".
 */
final class Fx {
    private static int now = 0;
    private static int counter = 0;

    private record Task(int at, ServerLevel level, String command) {
    }

    private static final List<Task> TASKS = new ArrayList<>();

    private Fx() {
    }

    static void init() {
        ServerTickEvents.END_SERVER_TICK.register(server -> {
            now++;
            if (TASKS.isEmpty()) {
                return;
            }
            List<Task> due = new ArrayList<>();
            for (Task t : TASKS) {
                if (t.at() <= now) {
                    due.add(t);
                }
            }
            TASKS.removeAll(due);
            for (Task t : due) {
                run(t.level(), t.command());
            }
        });
    }

    static int now() {
        return now;
    }

    static String newTag(String prefix) {
        return "ndex_" + prefix + "_" + (counter++);
    }

    // ---------------------------------------------------------------- commands

    static void run(ServerLevel level, String command) {
        var server = level.getServer();
        server.getCommands().performPrefixedCommand(
                server.createCommandSourceStack().withLevel(level).withSuppressedOutput(), command);
    }

    /** Runs a command a few ticks from now (0 = right away). */
    static void later(ServerLevel level, int delayTicks, String command) {
        if (delayTicks <= 0) {
            run(level, command);
        } else {
            TASKS.add(new Task(now + delayTicks, level, command));
        }
    }

    /** The "transformation:{...}" part of a display: rotation (x,y,z,w), size and offset. */
    static String tf(double[] q, double sx, double sy, double sz, Vec3 translation) {
        return String.format(Locale.ROOT,
                "transformation:{left_rotation:[%.5ff,%.5ff,%.5ff,%.5ff],right_rotation:[0f,0f,0f,1f],"
                        + "scale:[%.3ff,%.3ff,%.3ff],translation:[%.3ff,%.3ff,%.3ff]}",
                q[0], q[1], q[2], q[3], sx, sy, sz, translation.x, translation.y, translation.z);
    }

    static final double[] NO_ROTATION = {0.0, 0.0, 0.0, 1.0};

    /**
     * Creates a display showing the model "fantasy_weapons:<model>".
     * billboard = always faces the camera (for the standing "card" models);
     * smoothMove = follows tp commands smoothly over 2 ticks.
     */
    static void summon(ServerLevel level, String tag, String model, Vec3 pos, String transformation,
                       boolean billboard, boolean smoothMove) {
        summon(level, List.of(tag), model, pos, transformation, billboard, smoothMove);
    }

    /** Same, but the display carries several tags (for example one for its whole group and one of its own). */
    static void summon(ServerLevel level, List<String> tags, String model, Vec3 pos, String transformation,
                       boolean billboard, boolean smoothMove) {
        summon(level, tags, model, pos, transformation, billboard, smoothMove ? 2 : 0);
    }

    /**
     * Same, but the display glides for teleportTicks ticks whenever it is teleported: one tp command, a few ticks
     * later, makes it travel smoothly all the way (also for billboards, whose transformation cannot be used to move).
     */
    static void summon(ServerLevel level, String tag, String model, Vec3 pos, String transformation,
                       boolean billboard, int teleportTicks) {
        summon(level, List.of(tag), model, pos, transformation, billboard, teleportTicks);
    }

    static void summon(ServerLevel level, List<String> tags, String model, Vec3 pos, String transformation,
                       boolean billboard, int teleportTicks) {
        run(level, String.format(Locale.ROOT,
                "summon minecraft:item_display %.3f %.3f %.3f {Tags:[\"%s\"],"
                        + "item:{id:\"minecraft:paper\",count:1,components:{\"minecraft:item_model\":\"fantasy_weapons:%s\"}},"
                        + "item_display:\"none\",brightness:{sky:15,block:15},%s%s%s}",
                pos.x, pos.y, pos.z, String.join("\",\"", tags), model,
                billboard ? "billboard:\"center\"," : "",
                teleportTicks > 0 ? "teleport_duration:" + teleportTicks + "," : "",
                transformation));
    }

    /** Changes a display; the client animates the change over durationTicks. */
    static void animate(ServerLevel level, String tag, int durationTicks, String transformation) {
        run(level, String.format(Locale.ROOT,
                "data merge entity @e[tag=%s,limit=1] {start_interpolation:0,interpolation_duration:%d,%s}",
                tag, durationTicks, transformation));
    }

    /** Same as animate, but starts a few ticks from now. */
    static void animateLater(ServerLevel level, int delayTicks, String tag, int durationTicks, String transformation) {
        later(level, delayTicks, String.format(Locale.ROOT,
                "data merge entity @e[tag=%s,limit=1] {start_interpolation:0,interpolation_duration:%d,%s}",
                tag, durationTicks, transformation));
    }

    /**
     * Same as animateLater, but changes EVERY display with the tag (a group of pieces moving together).
     * "data merge" only accepts one entity at a time, so it is run once per display through "execute as".
     */
    static void animateAllLater(ServerLevel level, int delayTicks, String tag, int durationTicks, String transformation) {
        later(level, delayTicks, String.format(Locale.ROOT,
                "execute as @e[tag=%s] run data merge entity @s {start_interpolation:0,interpolation_duration:%d,%s}",
                tag, durationTicks, transformation));
    }

    static void killLater(ServerLevel level, int delayTicks, String tag) {
        later(level, delayTicks, "kill @e[tag=" + tag + "]");
    }

    static void teleport(ServerLevel level, String tag, Vec3 pos) {
        run(level, String.format(Locale.ROOT, "tp @e[tag=%s,limit=1] %.3f %.3f %.3f", tag, pos.x, pos.y, pos.z));
    }

    /** Same as teleport, a few ticks from now. */
    static void teleportLater(ServerLevel level, int delayTicks, String tag, Vec3 pos) {
        later(level, delayTicks, String.format(Locale.ROOT,
                "tp @e[tag=%s,limit=1] %.3f %.3f %.3f", tag, pos.x, pos.y, pos.z));
    }

    static void kill(ServerLevel level, String tag) {
        run(level, "kill @e[tag=" + tag + "]");
    }

    // ---------------------------------------------------------------- orientation maths
    // A display draws its model turned half a turn around Y first, then applies left_rotation.
    // So the rotation to send is  M * RotY(180deg)  where the columns of M say where the model's
    // X, Y and Z axes should point in the world.

    /** Model +X (the arrow's tip) points along f, the flat part stays level where it can. */
    static double[] arrowRotation(Vec3 f) {
        Vec3 up = new Vec3(0.0, 1.0, 0.0);
        Vec3 u = up.subtract(f.scale(up.dot(f)));
        if (u.lengthSqr() < 1.0e-6) {
            u = new Vec3(1.0, 0.0, 0.0).subtract(f.scale(f.x));
        }
        u = u.normalize();
        Vec3 s = f.cross(u);
        return columnsToQuat(f, u, s);
    }

    /** A ring that lies flat against the plane facing along f and is spun by theta around f. */
    static double[] ringRotation(Vec3 f, double theta) {
        Vec3 up = new Vec3(0.0, 1.0, 0.0);
        Vec3 a0 = f.cross(up);
        if (a0.lengthSqr() < 1.0e-6) {
            a0 = new Vec3(1.0, 0.0, 0.0);
        }
        a0 = a0.normalize();
        Vec3 a = a0.scale(Math.cos(theta)).add(f.cross(a0).scale(Math.sin(theta)));
        Vec3 b = a.cross(f);
        return columnsToQuat(a, f, b);
    }

    /** Rotation for a model whose X, Y and Z axes should point along c0, c1, c2 (right-handed, unit length). */
    static double[] frame(Vec3 c0, Vec3 c1, Vec3 c2) {
        return columnsToQuat(c0, c1, c2);
    }

    /** Quaternion (x, y, z, w) of  M * RotY(180deg),  M having the given columns. */
    private static double[] columnsToQuat(Vec3 c0, Vec3 c1, Vec3 c2) {
        Vec3 a = c0.scale(-1.0);
        Vec3 b = c1;
        Vec3 c = c2.scale(-1.0);
        double m00 = a.x, m10 = a.y, m20 = a.z;
        double m01 = b.x, m11 = b.y, m21 = b.z;
        double m02 = c.x, m12 = c.y, m22 = c.z;
        double tr = m00 + m11 + m22;
        double x, y, z, w;
        if (tr > 0.0) {
            double s = Math.sqrt(tr + 1.0) * 2.0;
            w = 0.25 * s;
            x = (m21 - m12) / s;
            y = (m02 - m20) / s;
            z = (m10 - m01) / s;
        } else if (m00 > m11 && m00 > m22) {
            double s = Math.sqrt(1.0 + m00 - m11 - m22) * 2.0;
            w = (m21 - m12) / s;
            x = 0.25 * s;
            y = (m01 + m10) / s;
            z = (m02 + m20) / s;
        } else if (m11 > m22) {
            double s = Math.sqrt(1.0 + m11 - m00 - m22) * 2.0;
            w = (m02 - m20) / s;
            x = (m01 + m10) / s;
            y = 0.25 * s;
            z = (m12 + m21) / s;
        } else {
            double s = Math.sqrt(1.0 + m22 - m00 - m11) * 2.0;
            w = (m10 - m01) / s;
            x = (m02 + m20) / s;
            y = (m12 + m21) / s;
            z = 0.25 * s;
        }
        return new double[]{x, y, z, w};
    }

    /** Flips q to the same side as prev so that animating between them takes the short way round. */
    static double[] sameSide(double[] prev, double[] q) {
        if (prev == null) {
            return q;
        }
        double dot = prev[0] * q[0] + prev[1] * q[1] + prev[2] * q[2] + prev[3] * q[3];
        return dot < 0.0 ? new double[]{-q[0], -q[1], -q[2], -q[3]} : q;
    }

    static Vec3 randomDirection(ThreadLocalRandom rng) {
        while (true) {
            Vec3 v = new Vec3(rng.nextDouble(-1, 1), rng.nextDouble(-1, 1), rng.nextDouble(-1, 1));
            double l = v.lengthSqr();
            if (l > 0.04 && l <= 1.0) {
                return v.scale(1.0 / Math.sqrt(l));
            }
        }
    }
}
