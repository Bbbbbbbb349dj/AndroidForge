// Nuvio Fusion output-grade shader. Operates on managed SDR output.
// The left half bypasses grading in split mode; a thin divider is drawn by this shader,
// not by Compose, so it is a visible check that the output hook actually executes.
//!PARAM fusion_brightness
//!TYPE float
//!MINIMUM -50
//!MAXIMUM 100
0
//!PARAM fusion_contrast
//!TYPE float
//!MINIMUM -30
//!MAXIMUM 40
18
//!PARAM fusion_saturation
//!TYPE float
//!MINIMUM -30
//!MAXIMUM 40
24
//!PARAM fusion_gamma
//!TYPE float
//!MINIMUM -30
//!MAXIMUM 40
-2
//!PARAM fusion_shadows
//!TYPE float
//!MINIMUM -30
//!MAXIMUM 40
0
//!PARAM fusion_highlights
//!TYPE float
//!MINIMUM -30
//!MAXIMUM 40
0
//!PARAM fusion_temperature
//!TYPE float
//!MINIMUM -30
//!MAXIMUM 40
0
//!PARAM fusion_split
//!TYPE float
//!MINIMUM 0
//!MAXIMUM 1
0
//!HOOK OUTPUT
//!BIND HOOKED
//!DESC Fusion output color grade
vec4 hook() {
    vec4 p = HOOKED_tex(HOOKED_pos);
    if (fusion_split > 0.5) {
        if (abs(HOOKED_pos.x - 0.5) < 1.0 / max(HOOKED_size.x, 1.0))
            return vec4(1.0, 1.0, 1.0, p.a);
        if (HOOKED_pos.x < 0.5) return p;
    }
    vec3 c = clamp(p.rgb, 0.0, 1.0);
    float y = dot(c, vec3(0.2126, 0.7152, 0.0722));
    // Soft S-curve anchors blacks and whites and boosts midtone separation.
    float yc = clamp(y + (fusion_contrast / 40.0) * (y - 0.5) * 4.0 * y * (1.0 - y), 0.0, 1.0);
    float exponent = exp2(-fusion_gamma / 50.0);
    // Smooth, independently weighted tonal adjustments. Keep the endpoints fixed.
    float shadowWeight = 4.0 * yc * pow(1.0 - yc, 3.0);
    float highlightWeight = 4.0 * pow(yc, 3.0) * (1.0 - yc);
    float adjusted = clamp(yc + fusion_shadows / 100.0 * shadowWeight
                             + fusion_highlights / 100.0 * highlightWeight, 0.0, 1.0);
    float ye = pow(adjusted, exponent);
    float gain = exp2(fusion_brightness / 65.0);
    // Rational shoulder: brighten while preserving highlight headroom.
    float outY = (gain * ye) / max(1.0 + (gain - 1.0) * ye, 0.0001);
    vec3 chroma = c - vec3(y);
    float sat = 1.0 + fusion_saturation / 38.0;
    // Scale chroma only as far as the target RGB gamut permits, avoiding clipped channels.
    // Warm/cool chroma offset with zero luma delta; fade it near black and white.
    vec3 warmth = vec3(0.64, -0.09, -0.994);
    warmth -= vec3(dot(warmth, vec3(0.2126, 0.7152, 0.0722)));
    vec3 d = chroma * sat + warmth * (fusion_temperature / 185.0) * (4.0 * y * (1.0 - y));
    float mx = max(max(d.r, d.g), d.b);
    float mn = min(min(d.r, d.g), d.b);
    float limit = min(1.0, min((1.0 - outY) / max(mx, 0.0001), outY / max(-mn, 0.0001)));
    return vec4(clamp(vec3(outY) + d * limit, 0.0, 1.0), p.a);
}
