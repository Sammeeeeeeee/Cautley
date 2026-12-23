package app.cautley

import android.graphics.RenderEffect
import android.graphics.RuntimeShader
import androidx.compose.ui.graphics.asComposeRenderEffect
import androidx.compose.ui.graphics.toArgb

/** Bends, blurs and lights whatever is behind the dock and the alphabet. */
class Glass {
    private val shader = RuntimeShader(GLASS)

    fun over(stage: Stage, colours: Colours, seen: Boolean): androidx.compose.ui.graphics.RenderEffect {
        val palette = colours.at(stage.paged)
        val box = stage.glass
        val motion = stage.motion
        shader.setFloatUniform("size", stage.size.width, stage.size.height)
        shader.setFloatUniform("box", box.center.x, box.center.y, box.width / 2, box.height / 2)
        val rail = stage.rail
        val drop = stage.drop
        shader.setFloatUniform("rail", rail.center.x, rail.center.y, rail.width / 2, rail.height / 2)
        shader.setFloatUniform("drop", drop.center.x, drop.center.y, drop.width / 2, drop.height / 2)
        shader.setFloatUniform("neck", lerp(52f, 1f, smooth(0f, .6f, motion.free)) * stage.dp)
        shader.setFloatUniform("shown", motion.out)
        shader.setFloatUniform("photo", if (palette.photo) 1f else 0f)
        // What shows through the window cannot be blurred, so there the glass itself is milkier.
        shader.setFloatUniform("milk", if (seen) 0f else 1f)
        // Words need a calmer ground than icons do.
        shader.setFloatUniform("frost", maxOf(smooth(.3f, 1f, motion.open), motion.card.coerceAtMost(1f)))
        shader.setFloatUniform("bend", stage.round)
        val menu = stage.menu
        shader.setFloatUniform("menu", menu.center.x, menu.center.y, if (motion.menu > .01f) menu.width / 2 else 0f, menu.height / 2)
        shader.setFloatUniform("menuBend", minOf(26 * stage.dp, menu.minDimension / 2))
        shader.setFloatUniform("dp", stage.dp)
        shader.setFloatUniform("dark", colours.run { lerp(if (home.dark) 1f else 0f, if (page.dark) 1f else 0f, stage.paged) })
        shader.setColorUniform("tint", palette.ink.toArgb())
        return RenderEffect.createRuntimeShaderEffect(shader, "content").asComposeRenderEffect()
    }
}

private const val GLASS = """
uniform shader content;
uniform float2 size;
uniform float4 box;
uniform float4 rail;
uniform float4 drop;
uniform float neck;
uniform float shown;
uniform float bend;
uniform float4 menu;
uniform float menuBend;
uniform float photo;
uniform float milk;
uniform float frost;
uniform float dp;
uniform float dark;
layout(color) uniform half4 tint;

float join(float a, float b, float k) {
    float h = max(k - abs(a - b), 0.0) / k;
    return min(a, b) - h * h * k * 0.25;
}

float pill(float2 p, float4 box, float r) {
    float2 q = abs(p - box.xy) - box.zw + r;
    return length(max(q, 0.0)) + min(max(q.x, q.y), 0.0) - r;
}

float shape(float2 p) {
    float d = pill(p, box, bend);
    if (menu.z > 0.0) d = min(d, pill(p, menu, menuBend));
    if (shown > 0.01) {
        float2 r = max(drop.zw, 0.01);
        float bead = (length((p - drop.xy) / r) - 1.0) * min(r.x, r.y);
        d = min(d, join(pill(p, rail, rail.z), bead, neck));
    }
    return d;
}

half4 at(float2 p) {
    return content.eval(clamp(p, float2(0.5), size - 0.5));
}

half4 main(float2 p) {
    half4 c = at(p);
    float d = shape(p);
    if (d > 0.0) {
        float shade = 1.0 - smoothstep(-16.0 * dp, 52.0 * dp, shape(p - float2(0.0, 12.0 * dp)));
        c = mix(c, half4(mix(tint.rgb * 0.25, half3(0.0), half(dark)), 1.0), half(shade * shade * mix(0.11, 0.45, dark)));
    }
    if (d < 1.0) {
        // Seen this wide, the glass has no creases where two shapes meet.
        float2 w = float2(7.0 * dp, 0.0);
        float2 lean = float2(shape(p + w.xy) - shape(p - w.xy), shape(p + w.yx) - shape(p - w.yx)) / (2.0 * w.x);
        float2 e = float2(1.2 * dp, 0.0);
        float2 n = float2(shape(p + e.xy) - shape(p - e.xy), shape(p + e.yx) - shape(p - e.yx));
        n /= max(length(n), 0.0001);
        float depth = clamp(-d / (24.0 * dp), 0.0, 1.0);
        float pull = pow(1.0 - depth, 2.2);
        float2 q = p - lean * pull * 34.0 * dp;
        float2 split = lean * pull * 2.5 * dp;
        float spread = mix(7.0 + 3.0 * frost, 1.4, pull) * dp;
        half4 s = half4(0.0);
        float total = 0.0;
        // A different turn for every pixel hides the pattern of the samples, like ground glass.
        float turn = 6.2832 * fract(52.983 * fract(dot(p, float2(0.06711, 0.00584))));
        for (int i = 0; i < 32; i++) {
            float r = sqrt((float(i) + 0.5) / 32.0);
            float a = float(i) * 2.39996 + turn;
            float2 u = q + float2(cos(a), sin(a)) * r * spread;
            float weight = exp(-2.0 * r * r);
            half4 seen = at(u);
            if (pull > 0.03) {
                seen.r = at(u - split).r;
                seen.b = at(u + split).b;
            }
            s += seen * half(weight);
            total += weight;
        }
        s /= half(total);
        s = mix(s, half4(mix(half3(1.0), tint.rgb, half(mix(0.10, 0.16, dark))), 1.0), half(mix(mix(0.34, 0.54, photo), 0.16, dark)));
        float calm = menu.z > 0.0 && pill(p, menu, menuBend) < 0.0 ? 1.3 : frost;
        s = mix(s, half4(mix(half3(0.97), tint.rgb * 0.04 + 0.15, half(dark)), 1.0), half(0.62 * max(max(calm, photo * dark * 0.8), milk) * mix(depth, 1.0, milk * 0.6)));
        float light = pow(max(dot(n, normalize(float2(-0.5, -0.85))), 0.0), 2.0)
            + 0.55 * pow(max(dot(n, normalize(float2(0.5, 0.85))), 0.0), 3.0);
        float rim = smoothstep(1.8 * dp, 0.4 * dp, -d);
        s.rgb += half(rim * light * mix(0.85, 0.6, dark));
        s.rgb -= half((1.0 - depth) * 0.014 * (1.0 - dark));
        s.a = max(s.a, max(s.r, max(s.g, s.b)));
        c = mix(c, s, half(clamp(0.5 - d, 0.0, 1.0)));
    }
    half a = clamp(c.a, 0.0, 1.0);
    return half4(clamp(c.rgb, half3(0.0), half3(a)), a);
}
"""
