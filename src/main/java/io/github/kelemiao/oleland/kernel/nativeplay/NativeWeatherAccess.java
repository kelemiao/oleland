package io.github.kelemiao.oleland.kernel.nativeplay;

/** Raw native Level interpolation components, not inferred from thunder*rain. */
public interface NativeWeatherAccess {
    float oleland$rain();
    float oleland$oldRain();
    float oleland$thunder();
    float oleland$oldThunder();
    void oleland$oldRain(float value);
    void oleland$oldThunder(float value);
}
