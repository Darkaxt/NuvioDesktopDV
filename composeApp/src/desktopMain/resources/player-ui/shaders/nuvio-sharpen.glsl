// NuvioDV: light contrast-adaptive sharpening of the drawn picture.
// After AMD FidelityFX CAS (https://gpuopen.com/fidelityfx-cas/, MIT licence), sharpening pass only.

//!HOOK OUTPUT
//!BIND HOOKED
//!DESC NuvioDV adaptive sharpening

#define SHARPNESS 0.4

vec4 hook() {
    vec4 center = HOOKED_texOff(vec2(0.0));
    vec3 up = HOOKED_texOff(vec2(0.0, -1.0)).rgb;
    vec3 left = HOOKED_texOff(vec2(-1.0, 0.0)).rgb;
    vec3 right = HOOKED_texOff(vec2(1.0, 0.0)).rgb;
    vec3 down = HOOKED_texOff(vec2(0.0, 1.0)).rgb;
    vec3 low = min(center.rgb, min(min(up, down), min(left, right)));
    vec3 high = max(center.rgb, max(max(up, down), max(left, right)));
    // Less where the local contrast is already high, so edges do not ring.
    vec3 amount = sqrt(clamp(min(low, 1.0 - high) / max(high, vec3(1e-4)), 0.0, 1.0));
    vec3 weight = -amount / mix(8.0, 5.0, SHARPNESS);
    vec3 sharp = (center.rgb + (up + left + right + down) * weight) / (1.0 + 4.0 * weight);
    return vec4(clamp(sharp, 0.0, 1.0), center.a);
}
