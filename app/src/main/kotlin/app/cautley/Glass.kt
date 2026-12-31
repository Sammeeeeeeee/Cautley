package app.cautley

import android.graphics.RenderEffect
import android.graphics.RuntimeShader
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawWithContent
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.graphics.BlendMode
import androidx.compose.ui.graphics.asComposeRenderEffect
import androidx.compose.ui.graphics.drawscope.translate
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.layer.GraphicsLayer
import androidx.compose.ui.graphics.layer.drawLayer
import androidx.compose.ui.graphics.rememberGraphicsLayer
import androidx.compose.ui.graphics.toArgb
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.IntSize
import kotlin.math.ceil
import kotlin.math.floor

/** Draws the content as it is, and keeps it in [layer] for the glass to look at. */
fun Modifier.seen(layer: GraphicsLayer) = graphicsLayer().drawWithContent {
    layer.record { this@drawWithContent.drawContent() }
    drawLayer(layer)
}

/**
 * Bends, blurs and lights whatever of [behind] is under the dock, a menu and the alphabet. The rest of the screen costs nothing.
 * It takes the place of what it covers, which with the phone's own wallpaper is partly see-through.
 */
@Composable
fun Glass(behind: GraphicsLayer, stage: Stage, colours: Colours, seen: Boolean) {
    val shader = remember(Thrift.on) { RuntimeShader((if (Thrift.on) THRIFTY else LAVISH) + GLASS) }
    val dock = rememberGraphicsLayer()
    val menu = rememberGraphicsLayer()
    val letters = rememberGraphicsLayer()
    Canvas(Modifier.fillMaxSize().graphicsLayer()) {
        if (stage.size.height == 0f) return@Canvas
        val motion = stage.motion
        val dp = stage.dp
        shader.look(stage, colours, seen)

        /** The glass inside [box], with room for its shadow. Every pane knows all of the glass, so they may overlap, but not end in the middle of any: there is nothing to look at beyond the edge. */
        fun pane(layer: GraphicsLayer, box: Rect) {
            val left = floor(box.left - 52 * dp).coerceAtLeast(0f)
            val top = floor(box.top - 40 * dp).coerceAtLeast(0f)
            val right = ceil(box.right + 52 * dp).coerceAtMost(size.width)
            val bottom = ceil(box.bottom + 64 * dp).coerceAtMost(size.height)
            if (right <= left || bottom <= top) return
            shader.setFloatUniform("from", left, top)
            layer.renderEffect = RenderEffect.createRuntimeShaderEffect(shader, "content").asComposeRenderEffect()
            layer.blendMode = BlendMode.Src
            layer.clip = true
            layer.topLeft = IntOffset(left.toInt(), top.toInt())
            layer.record(size = IntSize((right - left).toInt(), (bottom - top).toInt())) { translate(-left, -top) { drawLayer(behind) } }
            drawLayer(layer)
        }

        val pills = stage.pills
        var low = if (pills.isEmpty()) stage.glass else stage.glass.with(pills.first()).with(pills.last())
        // The neck between the two is a little wider than either.
        var side = if (motion.out > .01f) stage.rail.with(stage.drop).inflate(13 * dp) else null
        if (motion.menu > .01f) {
            val held = stage.menu
            val near = held.inflate(64 * dp)
            if (near.overlaps(low)) low = low.with(held) else if (side != null && near.overlaps(side)) side = side.with(held) else pane(menu, held)
        }
        pane(dock, low)
        side?.let { pane(letters, it) }
    }
}

private fun Rect.with(other: Rect) = Rect(minOf(left, other.left), minOf(top, other.top), maxOf(right, other.right), maxOf(bottom, other.bottom))

private fun RuntimeShader.look(stage: Stage, colours: Colours, seen: Boolean) {
    val palette = colours.at(stage.paged)
    val motion = stage.motion
    fun set(name: String, box: Rect) = setFloatUniform(name, box.center.x, box.center.y, box.width / 2, box.height / 2)
    setFloatUniform("size", stage.size.width, stage.size.height)
    set("box", stage.glass)
    val rail = stage.rail
    val halves = stage.halves
    setFloatUniform("rail", rail.center.x, rail.width / 2, rail.top + rail.width / 2, rail.bottom - rail.width / 2)
    setFloatUniform("halves", halves.x, halves.y)
    set("drop", stage.drop)
    setFloatUniform("neck", lerp(52f, 6f, motion.free.coerceIn(0f, 1f)) * stage.dp)
    setFloatUniform("shown", motion.out)
    setFloatUniform("photo", if (palette.photo) 1f else 0f)
    // What shows through the window cannot be blurred, so there the glass itself is milkier.
    setFloatUniform("milk", if (seen) 0f else 1f)
    // Words need a calmer ground than icons do.
    setFloatUniform("frost", maxOf(smooth(.3f, 1f, motion.open), motion.card.coerceAtMost(1f), motion.look.coerceIn(0f, 1f)))
    setFloatUniform("bend", stage.round)
    val menu = stage.menu
    set("menu", if (motion.menu > .01f) menu else Rect(menu.center, 0f))
    val pills = stage.pills
    // They stand in a row, except for the one that is held.
    val row = pills.sortedBy(Rect::height).getOrNull(pills.size / 2)
    val odd = row?.let { pills.maxBy { one -> kotlin.math.abs(one.height - it.height) } }
    fun middle(i: Int) = pills.getOrNull(i)?.center?.x ?: -1e5f
    fun half(i: Int) = pills.getOrNull(i)?.let { it.width / 2 } ?: 0f
    for (i in 0 until PILLS step 2) setFloatUniform("pills${i / 2}", middle(i), half(i), middle(i + 1), half(i + 1))
    setFloatUniform("row", row?.center?.y ?: 0f, row?.let { it.height / 2 } ?: 0f)
    if (row != null && odd != null) setFloatUniform("hop", odd.center.x, odd.center.y - row.center.y, (odd.height - row.height) / 2) else setFloatUniform("hop", 0f, 0f, 0f)
    setFloatUniform("menuBend", minOf(26 * stage.dp, menu.minDimension / 2))
    setFloatUniform("dp", stage.dp)
    setFloatUniform("dark", colours.run { lerp(if (home.dark) 1f else 0f, if (list.dark) 1f else 0f, stage.paged) })
    setColorUniform("tint", palette.ink.toArgb())
}

/** How many times it looks at what is behind each pixel, and whether three times as often near an edge, where it splits the colours. */
private const val LAVISH = "const int LOOKS = 32; const bool SPLITS = true;"
private const val THRIFTY = "const int LOOKS = 16; const bool SPLITS = false;"

/** How many pills it can show at a time. */
const val PILLS = 8

private const val GLASS = """
uniform shader content;
uniform float2 size;
uniform float2 from;
uniform float4 box;
uniform float4 rail;
uniform float2 halves;
uniform float4 drop;
uniform float neck;
uniform float shown;
uniform float bend;
uniform float4 menu;
uniform float menuBend;
uniform float4 pills0;
uniform float4 pills1;
uniform float4 pills2;
uniform float4 pills3;
uniform float2 row;
uniform float3 hop;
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

float2 closer(float x, float2 a, float2 b) {
    return abs(x - b.x) - b.y < abs(x - a.x) - a.y ? b : a;
}

// They stand in a row, so only the closest one matters. It is looked for once: a loop over them all, in every shape, was more than an emulator could take. One call inside another comes to nothing where there is no graphics chip, as in the tests.
float2 closest(float x) {
    float2 a = closer(x, pills0.xy, pills0.zw);
    a = closer(x, a, pills1.xy);
    a = closer(x, a, pills1.zw);
    a = closer(x, a, pills2.xy);
    a = closer(x, a, pills2.zw);
    a = closer(x, a, pills3.xy);
    return closer(x, a, pills3.zw);
}

float pill(float2 p, float2 one) {
    float2 at = abs(one.x - hop.x) < 0.5 ? row + hop.yz : row;
    return pill(p, float4(one.x, at.x, one.y, at.y), min(at.y, one.y));
}

float shape(float2 p, float2 one) {
    float d = pill(p, box, bend);
    if (menu.z > 0.0) d = min(d, pill(p, menu, menuBend));
    if (row.y > 0.0) d = min(d, pill(p, one));
    if (shown > 0.01) {
        float2 r = max(drop.zw, 0.01);
        float bead = (length((p - drop.xy) / r) - 1.0) * min(r.x, r.y);
        float y = p.y < (halves.x + halves.y) * 0.5 ? clamp(p.y, rail.z, halves.x) : clamp(p.y, halves.y, rail.w);
        d = min(d, join(length(p - float2(rail.x, y)) - rail.y, bead, neck));
    }
    return d;
}

half4 at(float2 p) {
    return content.eval(clamp(p, float2(0.5), size - 0.5) - from);
}

half4 main(float2 p) {
    p += from;
    half4 c = at(p);
    float2 one = closest(p.x);
    float d = shape(p, one);
    // Further out than any shadow falls.
    if (d > 64.0 * dp) return c;
    if (d > 0.0) {
        float shade = 1.0 - smoothstep(-16.0 * dp, 52.0 * dp, shape(p - float2(0.0, 12.0 * dp), one));
        c = mix(c, half4(mix(tint.rgb * 0.25, half3(0.0), half(dark)), 1.0), half(shade * shade * mix(0.11, 0.45, dark)));
    }
    if (d < 1.0) {
        float depth = clamp(-d / (24.0 * dp), 0.0, 1.0);
        float pull = pow(1.0 - depth, 2.2);
        float2 lean = float2(0.0);
        if (pull > 0.0) {
            // Seen this wide, the glass has no creases where two shapes meet.
            float2 w = float2(7.0 * dp, 0.0);
            lean = float2(shape(p + w.xy, one) - shape(p - w.xy, one), shape(p + w.yx, one) - shape(p - w.yx, one)) / (2.0 * w.x);
        }
        float2 q = p - lean * pull * 34.0 * dp;
        float2 split = lean * pull * 2.5 * dp;
        float spread = mix(7.0 + 3.0 * frost, 1.4, pull) * dp;
        half4 s = half4(0.0);
        float total = 0.0;
        // A different turn for every pixel hides the pattern of the samples, like ground glass.
        float turn = 6.2832 * fract(52.983 * fract(dot(p, float2(0.06711, 0.00584))));
        float2 way = float2(cos(turn), sin(turn));
        for (int i = 0; i < LOOKS; i++) {
            float far = (float(i) + 0.5) / float(LOOKS);
            float2 u = q + way * sqrt(far) * spread;
            // On by the golden angle, without asking for a sine every time.
            way = float2(-0.7373667 * way.x - 0.6754927 * way.y, 0.6754927 * way.x - 0.7373667 * way.y);
            float weight = exp(-2.0 * far);
            half4 seen = at(u);
            if (SPLITS && pull > 0.03) {
                seen.r = at(u - split).r;
                seen.b = at(u + split).b;
            }
            s += seen * half(weight);
            total += weight;
        }
        s /= half(total);
        s = mix(s, half4(mix(half3(1.0), tint.rgb, half(mix(0.10, 0.16, dark))), 1.0), half(mix(mix(0.34, 0.54, photo), 0.16, dark)));
        float calm = menu.z > 0.0 && pill(p, menu, menuBend) < 0.0 ? 1.3 : row.y > 0.0 && pill(p, one) < 0.0 ? 1.0 : frost;
        s = mix(s, half4(mix(half3(0.97), tint.rgb * 0.04 + 0.15, half(dark)), 1.0), half(0.62 * max(max(calm, photo * dark * 0.8), milk) * mix(depth, 1.0, milk * 0.6)));
        float rim = smoothstep(1.8 * dp, 0.4 * dp, -d);
        if (rim > 0.0) {
            float2 e = float2(1.2 * dp, 0.0);
            float2 n = float2(shape(p + e.xy, one) - shape(p - e.xy, one), shape(p + e.yx, one) - shape(p - e.yx, one));
            n /= max(length(n), 0.0001);
            float light = pow(max(dot(n, normalize(float2(-0.5, -0.85))), 0.0), 2.0)
                + 0.55 * pow(max(dot(n, normalize(float2(0.5, 0.85))), 0.0), 3.0);
            s.rgb += half(rim * light * mix(0.85, 0.6, dark));
        }
        s.rgb -= half((1.0 - depth) * 0.014 * (1.0 - dark));
        s.a = max(s.a, max(s.r, max(s.g, s.b)));
        c = mix(c, s, half(clamp(0.5 - d, 0.0, 1.0)));
    }
    half a = clamp(c.a, 0.0, 1.0);
    return half4(clamp(c.rgb, half3(0.0), half3(a)), a);
}
"""
