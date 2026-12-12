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
import java.util.Locale;
import java.util.UUID;

/**
 * "Void Slash": a slightly 3D purple slash ring (made from your picture, see tools/generate_effects.py) flies forward from the
 * player and disappears when it hits an enemy or a block.
 *
 * The picture is shown with a vanilla item_display entity that uses the model
 * assets/fantasy_weapons/items/void_slash.json. It glides forward by itself (display entities
 * interpolate), and the damage is worked out here on the server. Tuning numbers are at the top.
 */
public final class VoidSlash {
    // ---- tuning ----
    private static final double SPEED = 1.0;           // blocks per tick
    private static final int MAX_TICKS = 15;           // 15 blocks of range
    private static final double HALF_WIDTH = 1.5;      // slash is 3 blocks wide
    private static final double HALF_HEIGHT = 0.9;     // how far above/below it still hits
    private static final float DAMAGE = 7.0f;          // 3.5 hearts
    private static final double DROP = 0.7;            // the ring flies this far below eye level
    private static final double IMAGE_WIDTH = 3.0;     // size of the picture in blocks (sideways)
    private static final double IMAGE_DEPTH = 1.69;    // and front to back (the art is about 1.8:1)

    private static int counter = 0;

    private static final class Slash {
        ServerLevel level;
        UUID owner;
        Vec3 pos;
        Vec3 dir;
        String tag;
        double qy, qw;     // rotation of the picture around the vertical axis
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

        Slash s = new Slash();
        s.level = level;
        s.owner = player.getUUID();
        s.dir = dir;
        s.tag = "ndex_void_slash_" + (counter++);
        s.pos = player.getEyePosition().add(0.0, -DROP, 0.0).add(dir.scale(1.0));

        // turn the picture so its top edge points the way the slash travels (yaw only, so it lies flat)
        double fx = dir.x;
        double fz = dir.z;
        double yaw = (fx * fx + fz * fz) < 1.0e-6 ? 0.0 : Math.atan2(-fx, -fz);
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

        // the blade "glows" for the swing: purple burst around the sword hand
        Vec3 hand = player.getEyePosition().add(dir.scale(0.8)).add(0.0, -0.4, 0.0);
        level.sendParticles(ParticleTypes.WITCH, hand.x, hand.y, hand.z, 25, 0.35, 0.35, 0.35, 0.05);
        level.sendParticles(ParticleTypes.REVERSE_PORTAL, hand.x, hand.y, hand.z, 20, 0.3, 0.3, 0.3, 0.1);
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

        // first enemy touched
        AABB box = new AABB(s.pos, s.pos).inflate(HALF_WIDTH, HALF_HEIGHT, HALF_WIDTH);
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

    /** The slash disappears in a small purple puff. */
    private static void puff(Slash s, Vec3 p) {
        s.level.sendParticles(ParticleTypes.REVERSE_PORTAL, p.x, p.y, p.z, 30, 0.4, 0.4, 0.4, 0.15);
        s.level.sendParticles(ParticleTypes.WITCH, p.x, p.y, p.z, 20, 0.4, 0.3, 0.4, 0.05);
    }
}
