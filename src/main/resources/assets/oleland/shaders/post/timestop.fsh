#version 330

// Port of Ripples-of-the-Past's time stop shader (assets/jojo/shaders/program/time_stop.fsh,
// GPL-3.0, StandoByte): a circular burst from the centre of the screen that warps the picture,
// spins its hues and turns it upside-down-bright, and the rest of the world drained to grey.
// The block below replaces its loose uniforms with one std140 block; the timeline is driven
// from TimeStopEffect.

uniform sampler2D InSampler;

in vec2 texCoord;

layout(std140) uniform SamplerInfo {
    vec2 OutSize;
    vec2 InSize;
};

layout(std140) uniform TimestopConfig {
    vec2 Center;        // where the burst grows from, in screen uv (0.5, 0.5 = the middle)
    float Ticks;        // ticks since the effect began
    float EffectLength; // ticks the burst takes to grow and close again; 0 = no burst
    float Length;       // ticks the whole effect lasts
    float FadeInLength; // ticks at the end over which the colour comes back
    float Saturation;   // how grey the frozen picture is (0.2)
    float Pad;
};

out vec4 fragColor;

const vec3 Luma = vec3(0.30, 0.59, 0.11);

vec3 hue(float h) {
    float r = abs(h * 6.0 - 3.0) - 1.0;
    float g = 2.0 - abs(h * 6.0 - 2.0);
    float b = 2.0 - abs(h * 6.0 - 4.0);
    return clamp(vec3(r, g, b), 0.0, 1.0);
}

vec3 HSVtoRGB(vec3 hsv) {
    return ((hue(hsv.x) - 1.0) * hsv.y + 1.0) * hsv.z;
}

vec3 RGBtoHSV(vec3 rgb) {
    vec3 hsv = vec3(0.0);
    hsv.z = max(rgb.r, max(rgb.g, rgb.b));
    float mn = min(rgb.r, min(rgb.g, rgb.b));
    float c = hsv.z - mn;
    if (c != 0.0) {
        hsv.y = c / hsv.z;
        vec3 delta = (hsv.z - rgb) / c;
        delta.rgb -= delta.brg;
        delta.rg += vec2(2.0, 4.0);
        if (rgb.r >= hsv.z) {
            hsv.x = delta.b;
        } else if (rgb.g >= hsv.z) {
            hsv.x = delta.r;
        } else {
            hsv.x = delta.g;
        }
        hsv.x = fract(hsv.x / 6.0);
    }
    return hsv;
}

vec3 desaturate(vec3 rgb) {
    float saturation = Saturation;
    float timeLeft = Length - Ticks;
    if (FadeInLength > 0.0 && timeLeft < FadeInLength) {
        float fadeIn = max(timeLeft, 0.0) / FadeInLength;
        saturation = 1.0 - fadeIn * (1.0 - saturation);
    }
    float luma = dot(rgb, Luma);
    return mix(vec3(luma), rgb, clamp(saturation, 0.0, 1.0));
}

void main() {
    vec4 src = texture(InSampler, texCoord);
    vec3 rgb = src.rgb;
    if (Ticks <= 0.0) {
        fragColor = src;
        return;
    }
    if (EffectLength > 0.0) {
        float timing = Ticks / EffectLength;
        if (timing < 1.0) {
            // the circle: grows out of the centre, then falls back in
            float radius = timing < 0.8 ? timing * 1.25 : (1.0 - timing) * 5.0;
            float sizeMax = max(InSize.x, InSize.y) * 2.0;
            vec2 sizeCorr = InSize / sizeMax;
            vec2 texCoordCorr = texCoord * sizeCorr;
            vec2 centerCoord = Center * sizeCorr;

            float distFromCenter = distance(texCoordCorr, centerCoord);
            if (distFromCenter < radius) {
                float f = 1.0 - distFromCenter / radius;
                vec2 newCoord = Center + (texCoordCorr - centerCoord) * f / sizeCorr;
                vec3 rgbNew = texture(InSampler, newCoord).rgb;

                vec3 hsv = RGBtoHSV(rgbNew);
                hsv.x = fract(hsv.x + timing * 0.5 + 0.25);
                hsv.z = 0.4 + 0.4 * (1.0 - hsv.z);

                fragColor = vec4(HSVtoRGB(hsv), src.a);
                return;
            }
            if (timing < 0.8) {
                fragColor = src;
                return;
            }
        }
    }
    fragColor = vec4(desaturate(rgb), src.a);
}
