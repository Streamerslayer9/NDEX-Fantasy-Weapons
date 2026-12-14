package com.example.fantasyweapons;

import net.fabricmc.fabric.api.entity.event.v1.ServerLivingEntityEvents;
import net.fabricmc.fabric.api.event.lifecycle.v1.ServerTickEvents;
import net.minecraft.core.BlockPos;
import net.minecraft.core.particles.BlockParticleOption;
import net.minecraft.core.particles.ParticleTypes;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.sounds.SoundEvents;
import net.minecraft.sounds.SoundSource;
import net.minecraft.tags.DamageTypeTags;
import net.minecraft.world.damagesource.DamageSource;
import net.minecraft.world.entity.LivingEntity;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.phys.Vec3;

import java.util.HashMap;
import java.util.Iterator;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.UUID;

/**
 * "Earthbreaker Slam": hop up (charge), get driven back down with speed lines, then an
 * anime-style impact: sonic rings, golden shockwave, ground cracks, light pillar and thunder.
 * All the tuning numbers are at the top so they are easy to change.
 */
public final class MaceSlam {
    // ---- tuning ----
    private static final double HOP_SPEED = 0.85;      // upward launch speed (about 3-4 blocks high)
    private static final int WINDUP_TICKS = 10;        // half a second in the air before the slam
    private static final double SLAM_SPEED = 2.0;      // downward speed during the slam
    private static final double RADIUS = 6.0;          // shockwave radius in blocks
    private static final float DAMAGE = 16.0f;         // 8 hearts (everything in the shockwave)
    private static final double KNOCKBACK = 1.2;       // horizontal push at point-blank range
    private static final double KNOCKUP = 0.6;
    private static final int RING_TICKS = 6;           // the golden ring grows 1 block per tick
    private static final int WAVE_TICKS = 18;          // the shockwave picture grows and fades this long
    private static final double WAVE_START_SIZE = 2.0; // its width in blocks at the impact point
    private static final double WAVE_END_SIZE = 33.0;  // and when it is fully grown (about 16 blocks out)
    private static final double WAVE_END_THICKNESS = 2.5; // how much thicker (up/down) it gets while growing
    private static final int WAVE_FADE_START = 10;     // from this tick it flattens away and dims
    private static final int TIMEOUT_TICKS = 80;       // safety: give up if the player never lands
    private static final int CRACK_SPOKES = 10;        // ground cracks radiating from the impact

    private static final class State {
        int age = 0;
        int ringAge = -1;          // -1 = not landed yet
        double ix, iy, iz;         // impact position
        ServerLevel level;         // world of the impact
        String tag;                // tag of the shockwave display entity
        BlockState ground = Blocks.STONE.defaultBlockState();
    }

    private static final Map<UUID, State> ACTIVE = new HashMap<>();

    private MaceSlam() {
    }

    public static void init() {
        ServerTickEvents.END_SERVER_TICK.register(server -> {
            Iterator<Map.Entry<UUID, State>> it = ACTIVE.entrySet().iterator();
            while (it.hasNext()) {
                Map.Entry<UUID, State> entry = it.next();
                ServerPlayer player = server.getPlayerList().getPlayer(entry.getKey());
                if (player == null || !player.isAlive()) {
                    killWave(entry.getValue());
                    it.remove();
                    continue;
                }
                if (tick(player, entry.getValue())) {
                    killWave(entry.getValue());
                    it.remove();
                }
            }
        });

        // The slam cancels the fall damage of its own landing.
        ServerLivingEntityEvents.ALLOW_DAMAGE.register((entity, source, amount) -> {
            if (entity instanceof ServerPlayer player
                    && ACTIVE.containsKey(player.getUUID())
                    && source.is(DamageTypeTags.IS_FALL)) {
                return false;
            }
            return true;
        });
    }

    /** Begins the ability. Returns false if the player is already mid-slam. */
    public static boolean start(ServerPlayer player) {
        if (ACTIVE.containsKey(player.getUUID())) {
            return false;
        }
        ACTIVE.put(player.getUUID(), new State());
        ServerLevel level = (ServerLevel) player.level();

        // charge: lift off in a burst of golden light
        player.setDeltaMovement(0.0, HOP_SPEED, 0.0);
        player.hurtMarked = true;
        level.playSound(null, player.getX(), player.getY(), player.getZ(),
                SoundEvents.MACE_SMASH_AIR, SoundSource.PLAYERS, 1.2f, 0.7f);
        // heavy armour-like clank as the mace is hefted, then a rising power charge while it hangs in the air
        Vec3 here = new Vec3(player.getX(), player.getY() + 1.0, player.getZ());
        Sfx.play(level, "item.armor.equip_netherite", here, 1.2f, 0.7f);
        Sfx.later(level, 2, "block.beacon.power_select", here, 0.9f, 0.6f);
        Sfx.later(level, 6, "block.beacon.activate", here, 0.8f, 1.5f);
        level.sendParticles(ParticleTypes.CLOUD, player.getX(), player.getY() + 0.1, player.getZ(),
                25, 0.5, 0.05, 0.5, 0.08);
        level.sendParticles(ParticleTypes.WAX_ON, player.getX(), player.getY() + 0.2, player.getZ(),
                30, 0.5, 0.1, 0.5, 0.3);
        return true;
    }

    /** Returns true when this player's slam is finished. */
    private static boolean tick(ServerPlayer player, State s) {
        ServerLevel level = (ServerLevel) player.level();
        s.age++;

        // aftermath: shockwave ring, cracks and dust keep spreading
        if (s.ringAge >= 0) {
            ringTick(level, s);
            return s.ringAge >= WAVE_TICKS;
        }

        if (s.age > TIMEOUT_TICKS) {
            return true;
        }

        if (s.age < WINDUP_TICKS) {
            // charging: a golden spiral winds up around the player
            for (int k = 0; k < 2; k++) {
                double a = s.age * 0.9 + k * Math.PI;
                double rr = 0.9;
                level.sendParticles(ParticleTypes.WAX_ON,
                        player.getX() + Math.cos(a) * rr, player.getY() + 0.2 + (s.age % 5) * 0.4,
                        player.getZ() + Math.sin(a) * rr, 1, 0.0, 0.0, 0.0, 0.0);
            }
            level.sendParticles(ParticleTypes.END_ROD, player.getX(), player.getY() + 1.0, player.getZ(),
                    1, 0.3, 0.5, 0.3, 0.02);
            return false;
        }

        if (s.age == WINDUP_TICKS) {
            level.playSound(null, player.getX(), player.getY(), player.getZ(),
                    SoundEvents.MACE_SMASH_AIR, SoundSource.PLAYERS, 1.2f, 0.5f);
            // the dive: a deep falling rush
            Sfx.play(level, "entity.ender_dragon.flap", new Vec3(player.getX(), player.getY() + 1.0, player.getZ()), 1.2f, 0.5f);
        }

        // slam: keep driving straight down, with anime speed lines streaking above
        player.setDeltaMovement(0.0, -SLAM_SPEED, 0.0);
        player.hurtMarked = true;
        for (int i = 0; i < 4; i++) {
            level.sendParticles(ParticleTypes.END_ROD,
                    player.getX(), player.getY() + 1.0 + i * 0.9, player.getZ(),
                    2, 0.35, 0.1, 0.35, 0.0);
        }
        level.sendParticles(ParticleTypes.ELECTRIC_SPARK, player.getX(), player.getY() + 0.8, player.getZ(),
                4, 0.4, 0.6, 0.4, 0.2);

        if (s.age >= WINDUP_TICKS + 2 && player.onGround()) {
            impact(player, level, s);
        }
        return false;
    }

    private static void ringTick(ServerLevel level, State s) {
        s.ringAge++;
        waveDisplay(s);
        if (s.ringAge > RING_TICKS) {
            return;
        }
        double r = s.ringAge;

        // golden shockwave ring + bright white edge
        int points = (int) Math.max(16, r * 12);
        for (int i = 0; i < points; i++) {
            double a = (Math.PI * 2.0 * i) / points;
            double x = s.ix + Math.cos(a) * r;
            double z = s.iz + Math.sin(a) * r;
            level.sendParticles(ParticleTypes.WAX_ON, x, s.iy + 0.2, z, 1, 0.05, 0.05, 0.05, 0.0);
            if (i % 3 == 0) {
                level.sendParticles(ParticleTypes.END_ROD, x, s.iy + 0.3, z, 1, 0.0, 0.05, 0.0, 0.02);
            }
            if (i % 4 == 0) {
                level.sendParticles(ParticleTypes.CLOUD, x, s.iy + 0.15, z, 1, 0.1, 0.02, 0.1, 0.03);
            }
        }

        // cracks racing outward along the ground
        for (int k = 0; k < CRACK_SPOKES; k++) {
            double a = (Math.PI * 2.0 * k) / CRACK_SPOKES + (k % 2 == 0 ? 0.0 : 0.15);
            double x = s.ix + Math.cos(a) * r;
            double z = s.iz + Math.sin(a) * r;
            level.sendParticles(new BlockParticleOption(ParticleTypes.BLOCK, s.ground),
                    x, s.iy + 0.1, z, 5, 0.1, 0.05, 0.1, 0.15);
            level.sendParticles(ParticleTypes.ELECTRIC_SPARK, x, s.iy + 0.15, z, 2, 0.1, 0.05, 0.1, 0.1);
        }
    }

    // ---- shockwave picture (item_display entity using models/item/mace_shockwave.json) ----

    private static int counter = 0;

    private static void run(ServerLevel level, String command) {
        var server = level.getServer();
        server.getCommands().performPrefixedCommand(
                server.createCommandSourceStack().withLevel(level).withSuppressedOutput(), command);
    }

    private static String transform(double sx, double sy, double sz) {
        return String.format(Locale.ROOT,
                "transformation:{left_rotation:[0f,0f,0f,1f],right_rotation:[0f,0f,0f,1f],"
                        + "scale:[%.2ff,%.2ff,%.2ff],translation:[0f,0f,0f]}", sx, sy, sz);
    }

    /** Creates the shockwave picture lying flat on the ground at the impact point. */
    private static void spawnWave(ServerLevel level, State s) {
        s.level = level;
        s.tag = "ndex_mace_wave_" + (counter++);
        run(level, String.format(Locale.ROOT,
                "summon minecraft:item_display %.3f %.3f %.3f {Tags:[\"%s\"],"
                        + "item:{id:\"minecraft:paper\",count:1,components:{\"minecraft:item_model\":\"fantasy_weapons:mace_shockwave\"}},"
                        + "item_display:\"none\",brightness:{sky:15,block:15},%s}",
                s.ix, s.iy + 0.12, s.iz, s.tag, transform(WAVE_START_SIZE, 1.0, WAVE_START_SIZE)));
    }

    /** Drives the picture: it grows outward, then flattens and dims until it is gone. */
    private static void waveDisplay(State s) {
        if (s.tag == null) {
            return;
        }
        String sel = "@e[tag=" + s.tag + ",limit=1]";
        if (s.ringAge == 1) {
            // grow from the impact point to full size (the client animates it)
            run(s.level, String.format(Locale.ROOT,
                    "data merge entity %s {start_interpolation:0,interpolation_duration:%d,%s}",
                    sel, WAVE_TICKS - 1, transform(WAVE_END_SIZE, WAVE_END_THICKNESS, WAVE_END_SIZE)));
        } else if (s.ringAge == WAVE_FADE_START) {
            // flatten away while it finishes growing
            run(s.level, String.format(Locale.ROOT,
                    "data merge entity %s {start_interpolation:0,interpolation_duration:%d,%s}",
                    sel, WAVE_TICKS - WAVE_FADE_START, transform(WAVE_END_SIZE, 0.05, WAVE_END_SIZE)));
        }
        // dim in steps as it fades
        int dim = switch (s.ringAge) {
            case 12 -> 11;
            case 14 -> 7;
            case 16 -> 3;
            default -> -1;
        };
        if (dim >= 0) {
            run(s.level, String.format(Locale.ROOT, "data merge entity %s {brightness:{sky:%d,block:%d}}", sel, dim, dim));
        }
    }

    private static void killWave(State s) {
        if (s.tag != null && s.level != null) {
            run(s.level, "kill @e[tag=" + s.tag + "]");
        }
    }

    private static void impact(ServerPlayer player, ServerLevel level, State s) {
        s.ix = player.getX();
        s.iy = player.getY();
        s.iz = player.getZ();
        s.ringAge = 0;
        player.resetFallDistance();
        spawnWave(level, s);

        BlockState ground = level.getBlockState(BlockPos.containing(s.ix, s.iy - 0.5, s.iz));
        if (!ground.isAir()) {
            s.ground = ground;
        }

        // sound: crack of the ground, then thunder
        level.playSound(null, s.ix, s.iy, s.iz, SoundEvents.MACE_SMASH_GROUND_HEAVY, SoundSource.PLAYERS, 2.0f, 0.7f);
        level.playSound(null, s.ix, s.iy, s.iz, SoundEvents.LIGHTNING_BOLT_THUNDER, SoundSource.PLAYERS, 1.0f, 1.3f);
        level.playSound(null, s.ix, s.iy, s.iz, SoundEvents.ANVIL_LAND, SoundSource.PLAYERS, 1.0f, 0.6f);
        // rock breaking and a booming blast under the golden shockwave
        Vec3 at = new Vec3(s.ix, s.iy + 0.3, s.iz);
        Sfx.play(level, "entity.generic.explode", at, 1.6f, 0.7f);
        Sfx.play(level, "block.stone.break", at, 2.0f, 0.5f);
        Sfx.later(level, 2, "block.deepslate.break", at, 1.6f, 0.6f);
        Sfx.later(level, 3, "block.gravel.break", at, 1.4f, 0.7f);
        Sfx.later(level, 4, "block.beacon.deactivate", at, 1.0f, 1.2f);

        // the big flash: sonic rings and an explosion burst at the point of impact
        level.sendParticles(ParticleTypes.SONIC_BOOM, s.ix, s.iy + 0.5, s.iz, 1, 0.0, 0.0, 0.0, 0.0);
        level.sendParticles(ParticleTypes.SONIC_BOOM, s.ix, s.iy + 1.2, s.iz, 1, 0.0, 0.0, 0.0, 0.0);
        level.sendParticles(ParticleTypes.EXPLOSION_EMITTER, s.ix, s.iy + 0.5, s.iz, 1, 0.0, 0.0, 0.0, 0.0);
        level.sendParticles(ParticleTypes.FIREWORK, s.ix, s.iy + 0.3, s.iz, 50, 0.3, 0.2, 0.3, 0.35);

        // light pillar shooting into the sky
        for (int i = 0; i < 14; i++) {
            level.sendParticles(ParticleTypes.END_ROD, s.ix, s.iy + i * 0.8, s.iz, 4, 0.2, 0.2, 0.2, 0.03);
            level.sendParticles(ParticleTypes.WAX_ON, s.ix, s.iy + i * 0.8, s.iz, 3, 0.35, 0.2, 0.35, 0.0);
        }

        // ground chunks flung up around the player
        level.sendParticles(new BlockParticleOption(ParticleTypes.BLOCK, s.ground),
                s.ix, s.iy + 0.1, s.iz, 80, 1.5, 0.2, 1.5, 0.25);
        level.sendParticles(ParticleTypes.CLOUD, s.ix, s.iy + 0.2, s.iz, 40, 1.2, 0.1, 1.2, 0.15);

        // damage + knockback
        DamageSource source = level.damageSources().indirectMagic(player, player);
        List<LivingEntity> targets = level.getEntitiesOfClass(LivingEntity.class,
                player.getBoundingBox().inflate(RADIUS, 2.0, RADIUS),
                e -> e != player && e.isAlive() && !e.isSpectator());
        for (LivingEntity target : targets) {
            double dx = target.getX() - s.ix;
            double dz = target.getZ() - s.iz;
            double dist = Math.sqrt(dx * dx + dz * dz);
            if (dist > RADIUS) {
                continue;
            }
            target.hurtServer(level, source, DAMAGE);
            double nx = dist < 1.0e-3 ? 0.0 : dx / dist;
            double nz = dist < 1.0e-3 ? 0.0 : dz / dist;
            double falloff = 1.0 - 0.5 * (dist / RADIUS);
            Vec3 push = new Vec3(nx * KNOCKBACK * falloff, KNOCKUP, nz * KNOCKBACK * falloff);
            target.setDeltaMovement(target.getDeltaMovement().add(push));
            target.hurtMarked = true;
            Sfx.play(level, "entity.player.attack.knockback", target.position(), 1.2f, 0.7f);
            Sfx.play(level, "entity.iron_golem.damage", target.position(), 1.0f, 0.6f);
            // hit burst on everything caught in the wave
            level.sendParticles(ParticleTypes.CRIT, target.getX(), target.getY() + target.getBbHeight() * 0.5,
                    target.getZ(), 20, 0.3, 0.4, 0.3, 0.4);
            level.sendParticles(ParticleTypes.ELECTRIC_SPARK, target.getX(), target.getY() + target.getBbHeight() * 0.5,
                    target.getZ(), 10, 0.3, 0.4, 0.3, 0.3);
        }
    }
}
