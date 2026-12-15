#version 330

uniform sampler2D InSampler;

in vec2 texCoord;

layout(std140) uniform SamplerInfo {
    vec2 OutSize;
    vec2 InSize;
};

layout(std140) uniform TimestopConfig {
    float Saturation;
    float Flash;
    float Vignette;
    float Tint;
};

out vec4 fragColor;

const vec3 Luma = vec3(0.30, 0.59, 0.11);

void main() {
    vec4 src = texture(InSampler, texCoord);
    vec3 col = src.rgb;
    float luma = dot(col, Luma);
    vec3 gray = vec3(luma);
    // 时停中的画面：去饱和，略微偏冷蓝
    vec3 frozen = mix(gray, gray * vec3(0.80, 0.92, 1.14), clamp(Tint, 0.0, 1.0));
    col = mix(col, frozen, clamp(1.0 - Saturation, 0.0, 1.0));

    // 发动瞬间的白色闪白
    col = mix(col, vec3(1.0), clamp(Flash, 0.0, 1.0));

    // 暗角
    vec2 p = (texCoord - vec2(0.5)) * vec2(1.0, 1.0);
    float d = length(p);
    float vig = smoothstep(0.38, 0.88, d) * clamp(Vignette, 0.0, 1.0);
    col *= 1.0 - 0.80 * vig;

    fragColor = vec4(col, src.a);
}
