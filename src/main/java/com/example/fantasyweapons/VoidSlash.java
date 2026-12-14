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
import java.util.HashMap;
import java.util.Iterator;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.ThreadLocalRandom;

/**
 * "Void Slash": a wide, slightly 3D purple slash arch (made from your picture, see
 * tools/generate_effects.py) flies forward from the player with purple particles streaming behind
 * it, while purple particles also run along the sword. It disappears when it hits an enemy or a block.
 *
 * The picture is shown with a vanilla item_display entity that uses the model
 * assets/fantasy_weapons/items/void_slash.json. It glides forward by itself (display entities
 * interpolate), and the damage is worked out here on the server. Tuning numbers are at the top.
 */
public final class VoidSlash {
    // ---- tuning ----
    private static final double SPEED = 1.0;           // blocks per tick
    private static final int MAX_TICKS = 30;           // 30 blocks of range
    private static final double HALF_WIDTH = 3.2;      // the arch is 6.4 blocks wide
    private static final double HALF_DEPTH = 2.0;      // how far in front of / behind the middle still hits
    private static final double HALF_HEIGHT = 1.5;     // how far above/below it still hits
    private static final float DAMAGE = 14.0f;         // 7 hearts (hits the first enemy it touches)
    private static final double DROP = 0.7;            // the arch flies this far below eye level
    private static final double IMAGE_WIDTH = 6.4;     // size of the picture in blocks (sideways)
    private static final double IMAGE_DEPTH = 3.2;     // and front to back (stretched so the arch is thick, not skinny)
    private static final int BLADE_GLOW_TICKS = 20;    // purple particles run along the sword for 1 second

    private static int counter = 0;

    private static final class Slash {
        ServerLevel level;
        UUID owner;
        Vec3 pos;
        Vec3 dir;      // travel direction
        Vec3 side;     // horizontal, sideways
        String tag;
        double qy, qw; // rotation of the picture around the vertical axis
        int age = 0;
    }

    private static final List<Slash> ACTIVE = new ArrayList<>();
    private static final Map<UUID, Integer> BLADE_GLOW = new HashMap<>();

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

            Iterator<Map.Entry<UUID, Integer>> gi = BLADE_GLOW.entrySet().iterator();
            while (gi.hasNext()) {
                Map.Entry<UUID, Integer> entry = gi.next();
                ServerPlayer player = server.getPlayerList().getPlayer(entry.getKey());
                int left = entry.getValue();
                if (player == null || !player.isAlive() || left <= 0) {
                    gi.remove();
                    continue;
                }
                bladeGlow(player, left);
                entry.setValue(left - 1);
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
        s.tag = "ndex_void_slash_" + (counter++);
        s.pos = player.getEyePosition().add(0.0, -DROP, 0.0).add(dir.scale(1.0));

        // turn the picture so its top edge (the front of the arch) points the way the slash travels
        // (yaw only, so it lies flat; the display entity already turns items half a turn, hence atan2(x, z))
        double yaw = (dir.x * dir.x + dir.z * dir.z) < 1.0e-6 ? 0.0 : Math.atan2(dir.x, dir.z);
        s.qy = Math.sin(yaw / 2.0);
        s.qw = Math.cos(yaw / 2.0);

        // spawn the picture one block ahead, where the slash will be after its first tick
        Vec3 spawn = s.pos.add(dir.scale(SPEED));
        run(level, String.format(Locale.ROOT,
                "summon minecraft:item_display %.3f %.3f %.3f {Tags:[\"%s\"],"
                        + "item:{id:\"minecraft:paper\",count:1,components:{\"minecraft:item_model\":\"fantasy_weapons:void_slash\"}},"
                        + "item_display:\"none\",brightness:{sky:15,block:15},"
                        + "transformation:{left_rotation:[0f,%.5ff,0f,%.5ff],right_rotation:[0f,0f,0f,1f],"
                        + "scale:[%.2ff,1f,%.2ff],translation:[0f,0f,0f]}}",
                spawn.x, spawn.y, spawn.z, s.tag, s.qy, s.qw, IMAGE_WIDTH, IMAGE_DEPTH));
        ACTIVE.add(s);

        // a small purple flash at the sword hand, then particles keep running along the blade
        Vec3 hand = player.getEyePosition().add(dir.scale(0.8)).add(0.0, -0.4, 0.0);
        level.sendParticles(ParticleTypes.WITCH, hand.x, hand.y, hand.z, 10, 0.3, 0.3, 0.3, 0.05);
        level.sendParticles(ParticleTypes.REVERSE_PORTAL, hand.x, hand.y, hand.z, 8, 0.25, 0.25, 0.25, 0.1);
        BLADE_GLOW.put(player.getUUID(), BLADE_GLOW_TICKS);

        // sound: a heavy sweep of the blade, a low void whoosh, the rift opening, a deep hum as the energy leaves
        Sfx.play(level, "entity.player.attack.sweep", hand, 1.4f, 0.6f);
        Sfx.play(level, "entity.enderman.teleport", hand, 1.1f, 0.5f);
        Sfx.later(level, 2, "entity.warden.sonic_boom", hand, 0.35f, 1.8f);
        Sfx.later(level, 3, "block.amethyst_block.resonate", hand, 0.9f, 0.5f);
    }

    /** Purple particles streaming along the sword in the player's hand (it follows the player). */
    private static void bladeGlow(ServerPlayer player, int ticksLeft) {
        ServerLevel level = (ServerLevel) player.level();
        Vec3 look = player.getLookAngle();
        Vec3 f = new Vec3(look.x, 0.0, look.z);
        f = f.lengthSqr() < 1.0e-4 ? new Vec3(0.0, 0.0, 1.0) : f.normalize();
        Vec3 right = new Vec3(-f.z, 0.0, f.x);
        Vec3 base = new Vec3(player.getX(), player.getY() + 1.0, player.getZ()).add(right.scale(0.4));
        ThreadLocalRandom rng = ThreadLocalRandom.current();
        for (int k = 0; k < 6; k++) {
            // points from the hilt up along the blade, which points forward and up
            Vec3 p = base.add(f.scale(0.2 + 0.25 * k)).add(0.0, 0.1 + 0.25 * k, 0.0);
            if (rng.nextDouble() < 0.7) {
                level.sendParticles(ParticleTypes.WITCH, p.x, p.y, p.z, 1, 0.05, 0.05, 0.05, 0.0);
            }
            if (k % 2 == 0) {
                level.sendParticles(ParticleTypes.REVERSE_PORTAL, p.x, p.y, p.z, 1, 0.08, 0.08, 0.08, 0.02);
            }
        }
    }

    /** Runs a command as the server, inside the slash's world. */
    private static void run(ServerLevel level, String command) {
        var server = level.getServer();
        server.getCommands().performPrefixedCommand(
                server.createCommandSourceStack().withLevel(level).withSuppressedOutput(), command);
    }

    private static void finish(Slash s) {
        run(s.level, "kill @e[tag=" + s.tag + "]");
    }

    /** Returns true when this slash is finished. */
    private static boolean tick(Slash s) {
        Player owner = s.level.getPlayerByUUID(s.owner);
        if (owner == null || !owner.isAlive()) {
            finish(s);
            return true;
        }

        // one tick after spawning, tell the picture to glide the whole way (the client animates it)
        if (s.age == 1) {
            Vec3 d = s.dir.scale(SPEED * MAX_TICKS);
            run(s.level, String.format(Locale.ROOT,
                    "data merge entity @e[tag=%s,limit=1] {start_interpolation:0,interpolation_duration:%d,"
                            + "transformation:{left_rotation:[0f,%.5ff,0f,%.5ff],right_rotation:[0f,0f,0f,1f],"
                            + "scale:[%.2ff,1f,%.2ff],translation:[%.3ff,%.3ff,%.3ff]}}",
                    s.tag, MAX_TICKS, s.qy, s.qw, IMAGE_WIDTH, IMAGE_DEPTH, d.x, d.y, d.z));
        }

        // move forward in two half-block steps so it cannot skip through thin walls
        for (int step = 0; step < 2; step++) {
            Vec3 next = s.pos.add(s.dir.scale(SPEED * 0.5));
            if (isSolid(s, next)) {
                puff(s, s.pos);
                finish(s);
                return true;
            }
            s.pos = next;
        }

        trail(s);

        // sound travelling with the slash: a low whoosh and a void hum that follow it
        if (s.age % 3 == 0) {
            Sfx.play(s.level, "entity.phantom.flap", s.pos, 0.6f, 0.5f);
        }
        if (s.age % 6 == 1) {
            Sfx.play(s.level, "block.respawn_anchor.ambient", s.pos, 0.7f, 1.5f);
        }

        // first enemy touched (inside the arch's footprint)
        AABB box = new AABB(s.pos, s.pos).inflate(HALF_WIDTH + 0.5, HALF_HEIGHT, HALF_WIDTH + 0.5);
        LivingEntity hit = null;
        double best = Double.MAX_VALUE;
        for (LivingEntity e : s.level.getEntitiesOfClass(LivingEntity.class, box,
                e -> e != owner && e.isAlive() && !e.isSpectator())) {
            Vec3 v = e.getBoundingBox().getCenter().subtract(s.pos);
            if (Math.abs(v.dot(s.side)) > HALF_WIDTH + 0.3
                    || Math.abs(v.dot(s.dir)) > HALF_DEPTH
                    || Math.abs(v.y) > HALF_HEIGHT) {
                continue;
            }
            double d = e.distanceToSqr(s.pos);
            if (d < best) {
                best = d;
                hit = e;
            }
        }
        if (hit != null) {
            DamageSource source = s.level.damageSources().indirectMagic(owner, owner);
            hit.hurtServer(s.level, source, DAMAGE);
            Sfx.play(s.level, "entity.player.attack.crit", s.pos, 1.2f, 0.7f);
            Sfx.play(s.level, "entity.enderman.hurt", s.pos, 0.8f, 0.6f);
            puff(s, s.pos);
            finish(s);
            return true;
        }

        s.age++;
        if (s.age >= MAX_TICKS) {
            puff(s, s.pos);
            finish(s);
            return true;
        }
        return false;
    }

    private static boolean isSolid(Slash s, Vec3 p) {
        BlockPos bp = BlockPos.containing(p);
        return !s.level.getBlockState(bp).getCollisionShape(s.level, bp).isEmpty();
    }

    /** Purple particles streaming off the whole arch and left hanging behind it. */
    private static void trail(Slash s) {
        ThreadLocalRandom rng = ThreadLocalRandom.current();
        for (int i = 0; i <= 14; i++) {
            double t = -1.0 + i / 7.0;                                   // -1 .. 1 across the arch
            double fwd = IMAGE_DEPTH * 0.5 - IMAGE_DEPTH * t * t;        // the middle leads, the ends trail
            Vec3 p = s.pos.add(s.side.scale(t * HALF_WIDTH)).add(s.dir.scale(fwd));
            Vec3 behind = p.subtract(s.dir.scale(rng.nextDouble(0.0, 1.0)));
            s.level.sendParticles(ParticleTypes.WITCH, behind.x, behind.y, behind.z, 1, 0.06, 0.06, 0.06, 0.0);
            if (i % 2 == 0) {
                s.level.sendParticles(ParticleTypes.REVERSE_PORTAL, p.x, p.y, p.z, 1, 0.1, 0.1, 0.1, 0.03);
            }
        }
    }

    /** The slash disappears in a purple puff. */
    private static void puff(Slash s, Vec3 p) {
        // the energy collapses with a low void pop
        Sfx.play(s.level, "block.respawn_anchor.deplete", p, 0.9f, 1.3f);
        Sfx.play(s.level, "entity.enderman.teleport", p, 0.8f, 0.7f);
        s.level.sendParticles(ParticleTypes.REVERSE_PORTAL, p.x, p.y, p.z, 40, 1.2, 0.4, 1.2, 0.15);
        s.level.sendParticles(ParticleTypes.WITCH, p.x, p.y, p.z, 30, 1.2, 0.3, 1.2, 0.05);
    }
}
