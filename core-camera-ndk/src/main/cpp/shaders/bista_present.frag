#version 460
// BISTA Phase 1 Pure Vulkan Swapchain Viewfinder Fragment Shader

layout(set = 0, binding = 0) uniform sampler2D uPreviewTex;
layout(location = 0) in vec2 vUv;
layout(location = 0) out vec4 outColor;

void main() {
    vec3 rgb = texture(uPreviewTex, clamp(vUv, vec2(0.0), vec2(1.0))).rgb;
    outColor = vec4(rgb, 1.0);
}
