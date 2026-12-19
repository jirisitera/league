#version 330
#extension GL_ARB_separate_shader_objects : require

uniform sampler2D InSampler;
layout(location = 0) in vec2 texCoord;
layout(location = 0) out vec4 fragColor;

void main() {
    ivec2 size = textureSize(InSampler, 0);
    ivec2 pixel = clamp(ivec2(texCoord * vec2(size)), ivec2(0), size - 1);
    if (texelFetch(InSampler, pixel, 0).a > 0.5) {
        fragColor = vec4(0.0);
        return;
    }
    vec4 nearest = vec4(0.0);
    float distance = 10.0;
    for (int y = -2; y <= 2; y++) {
        for (int x = -2; x <= 2; x++) {
            float d = length(vec2(x, y));
            vec4 sampleColor = texelFetch(InSampler, clamp(pixel + ivec2(x, y), ivec2(0), size - 1), 0);
            if (sampleColor.a > 0.5 && d < distance) {
                nearest = sampleColor;
                distance = d;
            }
        }
    }
    bool selected = nearest.r > nearest.g * 1.5 && nearest.r > nearest.b * 1.5;
    vec3 color = selected ? vec3(1.0, 0.15, 0.22) : nearest.rgb;
    float opacity = selected ? (distance <= 2.0 ? 1.0 : 0.0) : (distance <= 1.42 ? 0.95 : 0.0);
    fragColor = vec4(color, opacity * nearest.a);
}
