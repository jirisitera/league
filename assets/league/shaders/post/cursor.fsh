#version 330
#extension GL_ARB_separate_shader_objects : require

uniform sampler2D InSampler;
uniform sampler2D CursorSampler;
uniform sampler2D AttackCursorSampler;
layout(location = 0) in vec2 texCoord;
layout(location = 0) out vec4 fragColor;

ivec3 data(int x, int y) {
    return ivec3(round(texelFetch(InSampler, ivec2(x, y), 0).rgb * 255.0));
}

vec2 angles(int x, int y, float pitchRange) {
    ivec3 a = data(x, y), b = data(x + 1, y);
    return vec2(float(a.r * 65536 + a.g * 256 + b.g) / 16777215.0 * 1440.0 - 720.0,
        float(a.b * 256 + b.r) / 65535.0 * pitchRange - pitchRange * 0.5);
}

void main() {
    // preserve the world; hide only the eight pixels used for mouse data.
    vec2 screenSize = vec2(textureSize(InSampler, 0));
    ivec2 scenePixel = ivec2(texCoord * screenSize);
    bool metadata = (scenePixel.y == 19 && scenePixel.x < 5) || (scenePixel.y == 16 && scenePixel.x >= 26 && scenePixel.x <= 28);
    vec2 sceneUv = texCoord + (metadata ? vec2(0.0, 1.0) / screenSize : vec2(0.0));
    vec3 color = texture(InSampler, sceneUv).rgb;
    if (data(4, 19) == ivec3(91, 126, 209)) {
        vec2 limit = vec2(90.0, 90.0 / (16.0 / 9.0));
        vec2 mouse = angles(0, 19, 360.0);
        // local underwater uv angles provide smooth movement between server packets.
        // during a bundled pitch correction the server baseline takes precedence.
        if (data(3, 19).b != 255 && data(28, 16) == ivec3(91, 126, 209)) {
            vec2 raw = angles(26, 16, 180.0);
            vec2 baseline = angles(2, 19, 180.0);
            vec2 delta = vec2(mod(raw.x - baseline.x + 720.0, 1440.0) - 720.0, raw.y - baseline.y);
            mouse += delta;
        }
        // fit the same 16:9 canvas on every window shape and scale the sprite in whole pixels.
        vec2 canvas = vec2(16.0 / 9.0, 1.0) * min(screenSize.y, screenSize.x / (16.0 / 9.0));
        vec2 uv = 0.5 + clamp(mouse / (2.0 * limit), -0.5, 0.5) * canvas / screenSize;
        vec2 pixel = floor((vec2(gl_FragCoord.x, screenSize.y - gl_FragCoord.y) - uv * screenSize) / max(1.0, round(screenSize.y / 540.0)));
        if (all(greaterThanEqual(pixel, vec2(0))) && all(lessThan(pixel, vec2(32)))) {
            int mode = data(1, 19).b;
            vec4 cursor = mode >= 64 ? texelFetch(AttackCursorSampler, ivec2(pixel), 0)
                : texelFetch(CursorSampler, ivec2(pixel), 0);
            if (mode >= 192) {
                cursor.rgb *= vec3(1.0, 0.30, 0.30);
            }
            color = mix(color, cursor.rgb, cursor.a);
        }
    }
    fragColor = vec4(color, 1.0);
}
