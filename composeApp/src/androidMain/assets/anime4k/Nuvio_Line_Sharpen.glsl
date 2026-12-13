//!DESC Nuvio-Line-Sharpen
//!HOOK MAIN
//!BIND HOOKED
// A source-resolution, five-tap luminance unsharp mask with bounded overshoot.
#define NUVIO_SHARPEN_STRENGTH 0.45
float nuvio_luma(vec3 rgb) { return dot(rgb, vec3(0.2126, 0.7152, 0.0722)); }
vec4 hook() {
    vec4 center = HOOKED_texOff(vec2(0.0, 0.0));
    float c = nuvio_luma(center.rgb);
    float n = nuvio_luma(HOOKED_texOff(vec2(0.0, -1.0)).rgb);
    float s = nuvio_luma(HOOKED_texOff(vec2(0.0, 1.0)).rgb);
    float w = nuvio_luma(HOOKED_texOff(vec2(-1.0, 0.0)).rgb);
    float e = nuvio_luma(HOOKED_texOff(vec2(1.0, 0.0)).rgb);
    float blur = (4.0 * c + n + s + w + e) * 0.125;
    float lo = min(c, min(min(n,s), min(w,e)));
    float hi = max(c, max(max(n,s), max(w,e)));
    float detail = c - blur;
    float sharpened = clamp(c + NUVIO_SHARPEN_STRENGTH * detail, lo, hi);
    return vec4(clamp(center.rgb + (sharpened - c), 0.0, 1.0), center.a);
}
