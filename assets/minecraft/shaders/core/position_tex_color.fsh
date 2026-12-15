#version 330
#extension GL_ARB_separate_shader_objects : require

#include <minecraft:dynamictransforms.glsl>

uniform sampler2D Sampler0;

layout(location = 0) in vec2 texCoord0;
layout(location = 1) in vec4 vertexColor;

layout(location = 0) out vec4 fragColor;
layout(location = 3) flat in int lookMark;
layout(location = 4) flat in vec2 lookAngles;

const int MARKER_Y = 16;
const int MARKER_X_MIN = 26;
const int MARKER_X_MAX = 28;
const ivec3 MARKER_COLOR = ivec3(91, 126, 209);

void main() {
    if (lookMark != 0) {
        ivec2 pixel = ivec2(gl_FragCoord.xy);

        // three metadata pixels sampled by the cursor post effect
        if (pixel.y != MARKER_Y ||
            pixel.x < MARKER_X_MIN ||
            pixel.x > MARKER_X_MAX) {
            discard;
        }

        // match the probe's 24-bit yaw and 16-bit pitch byte layout.
        float wrappedYaw = mod(lookAngles.x + 720.0, 1440.0);
        int encodedYaw = clamp(int(round(wrappedYaw / 1440.0 * 16777215.0)), 0, 16777215);

        int encodedPitch = clamp(int(round((lookAngles.y + 90.0) / 180.0 * 65535.0)), 0, 65535);

        ivec3 marker = pixel.x == 26 ? ivec3(encodedYaw >> 16, (encodedYaw >> 8) & 255, encodedPitch >> 8) : pixel.x == 27 ? ivec3(encodedPitch & 255, encodedYaw & 255, 0) : MARKER_COLOR;

        fragColor = vec4(vec3(marker) / 255.0, 1.0);
        return;
    }
    vec4 color = texture(Sampler0, texCoord0) * vertexColor;
    if (color.a == 0.0) {
        discard;
    }
    fragColor = color * ColorModulator;
}
