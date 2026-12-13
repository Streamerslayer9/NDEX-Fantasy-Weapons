package com.example.fantasyweapons;

import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.phys.Vec3;

import java.util.Locale;

/**
 * Sound helper for the weapon abilities. Sounds are played with the vanilla "playsound" command (by sound name, like
 * the effects in Fx), so any vanilla sound can be used by just writing its name, e.g. "entity.player.attack.sweep".
 * Volume above 1 carries further; pitch 0.5 = an octave lower, 2.0 = an octave higher.
 */
final class Sfx {
    private Sfx() {
    }

    private static String command(String sound, Vec3 at, float volume, float pitch) {
        return String.format(Locale.ROOT, "playsound minecraft:%s player @a %.2f %.2f %.2f %.2f %.2f",
                sound, at.x, at.y, at.z, volume, pitch);
    }

    /** Plays a sound right now. */
    static void play(ServerLevel level, String sound, Vec3 at, float volume, float pitch) {
        Fx.run(level, command(sound, at, volume, pitch));
    }

    /** Plays a sound a few ticks from now (for layering: a whoosh first, the crack a moment later). */
    static void later(ServerLevel level, int delayTicks, String sound, Vec3 at, float volume, float pitch) {
        Fx.later(level, delayTicks, command(sound, at, volume, pitch));
    }
}
