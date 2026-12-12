#version 460
// BISTA Phase 1 Pure Vulkan Swapchain Viewfinder Vertex Shader
// Renders previewWorkImg_ directly into Android SurfaceView VkSwapchainKHR
// (100% pure Vulkan — zero EGL/AHB/UBWC interop hazard!)

layout(push_constant) uniform PresentPush {
    vec2 scale;     // aspect-fit NDC scale (sx, sy)
    int rotMode;    // 0=0deg, 1=90cw, 2=180, 3=270cw
    int mirrorH;    // 1=horizontal mirror (Front camera)
} pc;

layout(location = 0) out vec2 vUv;

void main() {
    // Vulkan NDC: (-1,-1) = Top-Left, (+1,+1) = Bottom-Right
    const vec2 pos[4] = vec2[4](
        vec2(-1.0, -1.0),
        vec2( 1.0, -1.0),
        vec2(-1.0,  1.0),
        vec2( 1.0,  1.0)
    );
    const vec2 uv[4] = vec2[4](
        vec2(0.0, 0.0),
        vec2(1.0, 0.0),
        vec2(0.0, 1.0),
        vec2(1.0, 1.0)
    );

    vec2 p = pos[gl_VertexIndex] * pc.scale;
    gl_Position = vec4(p, 0.0, 1.0);

    vec2 t = uv[gl_VertexIndex];
    if (pc.mirrorH != 0) {
        t.x = 1.0 - t.x;
    }

    vec2 r = t;
    if (pc.rotMode == 1) {        // 90 deg CW (Rear sensor in Portrait)
        r = vec2(t.y, 1.0 - t.x);
    } else if (pc.rotMode == 2) { // 180 deg
        r = vec2(1.0 - t.x, 1.0 - t.y);
    } else if (pc.rotMode == 3) { // 270 deg CW (Front sensor in Portrait)
        r = vec2(1.0 - t.y, t.x);
    }
    vUv = r;
}
