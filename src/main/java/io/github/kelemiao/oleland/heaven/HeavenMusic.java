package io.github.kelemiao.oleland.heaven;

import net.minecraft.client.resources.sounds.AbstractSoundInstance;
import net.minecraft.client.resources.sounds.SoundInstance;
import net.minecraft.client.resources.sounds.TickableSoundInstance;
import net.minecraft.sounds.SoundSource;

/**
 * 天堂制造 BGM（Crucified）的实例。
 *
 * <p>做成 {@link TickableSoundInstance} 是为了让 {@code SoundEngine} 每 tick 重读一次音量
 * （tickInGameSound 里对 tickable 音效每拍 {@code calculateVolume} 一次），这样
 * {@link #fadeTo(float)} 改的响度才会真的落到声道上；普通的 SimpleSoundInstance
 * 只在起播时设一次音量。
 */
public final class HeavenMusic extends AbstractSoundInstance implements TickableSoundInstance {
    private boolean stopped;

    public HeavenMusic() {
        super(HeavenAnimation.MUSIC_ID, SoundSource.RECORDS, SoundInstance.createUnseededRandom());
        this.volume = 1.0F;
        this.pitch = 1.0F;
        this.attenuation = SoundInstance.Attenuation.NONE;
        this.relative = true;
    }

    @Override
    public void tick() {
    }

    @Override
    public boolean isStopped() {
        return stopped;
    }

    /** 改响度（0–1）；下一 tick 的 {@code calculateVolume} 会读到。 */
    void fadeTo(float volume) {
        this.volume = Math.max(0.0F, Math.min(1.0F, volume));
    }

    /** 让 {@code SoundEngine} 下一 tick 把这条声音关掉。 */
    void stopNow() {
        this.stopped = true;
    }
}
