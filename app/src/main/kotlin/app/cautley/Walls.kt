package app.cautley

import android.content.Context
import android.graphics.Bitmap
import android.graphics.ImageDecoder
import android.graphics.Paint
import android.graphics.Rect
import android.graphics.RuntimeShader
import androidx.annotation.RawRes
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.spring
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.clickable
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.wrapContentHeight
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.BasicText
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawWithContent
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.RoundRect
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.BlendMode
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.CompositingStrategy
import androidx.compose.ui.graphics.FilterQuality
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.clipPath
import androidx.compose.ui.graphics.drawscope.translate
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.lerp
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.imageResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlin.math.max
import kotlin.math.roundToInt
import android.graphics.Picture as Recording
import android.text.format.DateUtils
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.ui.graphics.drawscope.DrawScope
import kotlinx.coroutines.launch

enum class Style { Subjects, Photos, Space, Art, Abstract, Colour, Minimal }

/**
 * The wallpapers that come with the launcher. Of each [photo] it is written down how [near] everything is.
 * The last ones are not photos but little programs, which draw one for the light and one for the dark.
 */
enum class Wall(val says: String, val by: String, val kind: Style, @RawRes val photo: Int = 0, @RawRes private val near: Int = 0, val code: String = "") {
    Hatteras("Cape Hatteras", HIGHSMITH, Style.Subjects, R.raw.hatteras, R.raw.hatteras_near),
    Moon("Supermoon", "Jordan Salkin, NASA", Style.Subjects, R.raw.moon, R.raw.moon_near),
    Horse("Horse, Tang dynasty", CLEVELAND, Style.Subjects, R.raw.horse, R.raw.horse_near),
    Saguaro("Saguaro", HIGHSMITH, Style.Subjects, R.raw.saguaro, R.raw.saguaro_near),
    Bobcat("Bobcat", "Carla Thomas, NASA", Style.Subjects, R.raw.bobcat, R.raw.bobcat_near),
    Head("Idealized Head", CLEVELAND, Style.Subjects, R.raw.head, R.raw.head_near),
    Liberty("Statue of Liberty", HIGHSMITH, Style.Subjects, R.raw.liberty, R.raw.liberty_near),
    Longhorn("Longhorn", HIGHSMITH, Style.Subjects, R.raw.longhorn, R.raw.longhorn_near),
    Ibis("Ibis Eating a Lizard", CLEVELAND, Style.Subjects, R.raw.ibis, R.raw.ibis_near),
    Sierra("Sierra Nevada", HIGHSMITH, Style.Photos, R.raw.sierra, R.raw.sierra_near),
    Dune("Dune", HIGHSMITH, Style.Photos, R.raw.dune, R.raw.dune_near),
    Redwoods("Redwoods", HIGHSMITH, Style.Photos, R.raw.redwoods, R.raw.redwoods_near),
    Neon("Pink Champagne", HIGHSMITH, Style.Photos, R.raw.neon, R.raw.neon_near),
    Aurora("Aurora", NASA, Style.Space, R.raw.aurora, R.raw.aurora_near),
    Cities("Cities at night", NASA, Style.Space, R.raw.cities, R.raw.cities_near),
    Desert("Desert from orbit", NASA, Style.Space, R.raw.desert, R.raw.desert_near),
    Andromeda("Andromeda", "NASA/JPL-Caltech", Style.Space, R.raw.andromeda, R.raw.andromeda_near),
    Nebula("Nebula", "NASA/JPL-Caltech/University of Colorado", Style.Space, R.raw.nebula, R.raw.nebula_near),
    Fuji("South Wind, Clear Sky, Hokusai", CLEVELAND, Style.Art, R.raw.fuji, R.raw.fuji_near),
    Rain("Sudden Shower, Hiroshige", CLEVELAND, Style.Art, R.raw.rain, R.raw.rain_near),
    Thief("Strawberry Thief, Morris", CLEVELAND, Style.Art, R.raw.thief, R.raw.thief_near),
    Flowers("Vase of Flowers, Redon", CLEVELAND, Style.Art, R.raw.flowers, R.raw.flowers_near),
    Plums("Plums, Brookshaw", CLEVELAND, Style.Art, R.raw.plums, R.raw.plums_near),
    Silk("Silk", "Cautley", Style.Abstract, code = SILK_CODE),
    Lines("Lines", "Cautley", Style.Abstract, code = LINES_CODE),
    Tiles("Tiles", "Cautley", Style.Abstract, code = TILES_CODE),
    Dusk("Dusk", "Cautley", Style.Colour, code = DUSK_CODE),
    Bands("Bands", "Cautley", Style.Colour, code = BANDS_CODE),
    Reeds("Reeds", "Cautley", Style.Colour, code = REEDS_CODE),
    Dunes("Dunes", "Cautley", Style.Minimal, code = DUNES_CODE),
    Sun("Sun", "Cautley", Style.Minimal, code = SUN_CODE),
    Fold("Fold", "Cautley", Style.Minimal, code = FOLD_CODE);

    fun paint(context: Context, dark: Boolean, width: Int, height: Int) = if (photo == 0) run(dark, false, width, height) else middle(ImageDecoder.createSource(context.resources, photo), width, height)

    /** How near everything in it is: the nearer, the lighter. */
    fun near(context: Context, dark: Boolean, width: Int, height: Int) = if (near == 0) run(dark, true, width / 2, height / 2) else middle(ImageDecoder.createSource(context.resources, near), width / 4, height / 4)

    private fun run(dark: Boolean, only: Boolean, width: Int, height: Int): Bitmap {
        val shader = RuntimeShader(START + code + END)
        shader.setFloatUniform("size", width.toFloat(), height.toFloat())
        shader.setFloatUniform("dark", if (dark) 1f else 0f)
        shader.setFloatUniform("only", if (only) 1f else 0f)
        val recording = Recording()
        recording.beginRecording(width, height).drawPaint(Paint().apply { this.shader = shader })
        recording.endRecording()
        // Only the graphics chip runs these.
        return Bitmap.createBitmap(recording, width, height, Bitmap.Config.HARDWARE).copy(Bitmap.Config.ARGB_8888, false)
    }
}

/** The middle of [source], just big enough to cover this size. */
fun middle(source: ImageDecoder.Source, width: Int, height: Int) = ImageDecoder.decodeBitmap(source) { decoder, info, _ ->
    val cover = max(width / info.size.width.toFloat(), height / info.size.height.toFloat())
    val wide = (info.size.width * cover).roundToInt().coerceAtLeast(width)
    val tall = (info.size.height * cover).roundToInt().coerceAtLeast(height)
    decoder.setTargetSize(wide, tall)
    decoder.crop = Rect(0, 0, width, height).apply { offset((wide - width) / 2, (tall - height) / 2) }
    decoder.allocator = ImageDecoder.ALLOCATOR_SOFTWARE
}

/** Tries another wallpaper on, or with [dark] one for dark mode, in the same place where the clock is changed. */
@Composable
fun Walls(
    dark: Boolean, pictures: Pictures, muzei: App?, fitting: Fitting, stage: Stage, palette: Palette, night: Boolean, tell: (String) -> Unit, clock: () -> Unit,
) {
    val context = LocalContext.current
    val feel = LocalFeel.current
    val dp = stage.dp
    /** Without one it is those that hung before. */
    var kind by remember(dark) { mutableStateOf<Style?>(pictures.wall(dark)?.kind ?: Style.Subjects) }
    val scope = rememberCoroutineScope()
    val small by produceState<ImageBitmap?>(null) { value = withContext(Dispatchers.IO) { ImageBitmap.imageResource(context.resources, R.drawable.walls) } }

    Shelf(stage) {
        key(kind) {
            val come = remember { Animatable(0f) }
            LaunchedEffect(Unit) { come.animateTo(1f, spring(.72f, 260f)) }
            Row(Modifier.fillMaxSize().horizontalScroll(rememberScrollState()).padding(horizontal = 10.dp)) {
                fun Modifier.arrive(i: Int) = width(CELL.dp).fillMaxHeight().graphicsLayer {
                    val t = (come.value * (1 + i * .12f) - i * .12f).coerceAtLeast(0f)
                    translationX = (1 - t) * 40 * dp
                    alpha = t.coerceAtMost(1f)
                }
                fun DrawScope.ours(wall: Wall, at: Offset, side: Float) {
                    val from = at - Offset(side / 2, side / 2)
                    val image = small ?: return
                    // The drawn ones for the dark come after all the others.
                    val tile = if ((dark || night) && wall.photo == 0) wall.ordinal + Wall.entries.count { it.photo == 0 } else wall.ordinal
                    clipPath(card(from, side)) {
                        drawImage(
                            image, IntOffset(tile * image.height, 0), IntSize(image.height, image.height),
                            IntOffset(from.x.roundToInt(), from.y.roundToInt()), IntSize(side.roundToInt(), side.roundToInt()), filterQuality = FilterQuality.Medium,
                        )
                    }
                }
                if (kind == null) return@Row pictures.past.forEachIndexed { i, past ->
                    val photo by produceState<ImageBitmap?>(null, past.id) { if (past.wall == null) value = withContext(Dispatchers.IO) { opened(past.file, 8)?.asImageBitmap() } }
                    val says = past.says ?: "Photo, ${DateUtils.getRelativeTimeSpanString(past.id)}"
                    Tile(says, pictures.tries(past), palette, Modifier.arrive(i), { tell(says) }, { fitting.again(past, dark) }) { at, side ->
                        val image = photo
                        if (past.wall != null) ours(past.wall, at, side)
                        else if (image != null) clipPath(card(at - Offset(side / 2, side / 2), side)) { translate(at.x - side / 2, at.y - side / 2) { cover(image, Size(side, side)) } }
                    }
                }
                Canvas(
                    Modifier.arrive(0).semantics { contentDescription = "Your own photo" }
                        .clickable(null, null, onClick = { fitting.own(dark) }),
                ) {
                    val arm = 7 * density
                    drawRoundRect(palette.text, center - Offset(21 * density, 19.5f * density), Size(42 * density, 42 * density), CornerRadius(13 * density), alpha = .12f)
                    val at = center + Offset(0f, 1.5f * density)
                    drawLine(palette.text, at - Offset(arm, 0f), at + Offset(arm, 0f), 2 * density, StrokeCap.Round)
                    drawLine(palette.text, at - Offset(0f, arm), at + Offset(0f, arm), 2 * density, StrokeCap.Round)
                }
                Tile(
                    muzei?.name ?: "Get Muzei", pictures.muzei(dark), palette, Modifier.arrive(1),
                    { scope.launch { tell(withContext(Dispatchers.IO) { Muzei.work(context) }?.says ?: "New art every day, with the app Muzei") } }, { fitting.follow(dark, muzei != null) },
                ) { at, side ->
                    if (muzei != null) return@Tile muzei.list?.draw(this, at.x, at.y, side, palette) ?: Unit
                    drawPath(card(at - Offset(side / 2, side / 2), side), palette.text, alpha = .12f)
                    museum(at, palette.text)
                }
                Wall.entries.filter { it.kind == kind }.forEachIndexed { i, wall ->
                    Tile(wall.says, pictures.wall(dark) == wall, palette, Modifier.arrive(i + 2), { tell("${wall.says}, ${wall.by}") }, { fitting.choose(wall, dark) }) { at, side -> ours(wall, at, side) }
                }
            }
        }
    }

    val start = stage.glass.left
    val end = stage.place(PLACES - 1) - 28 * dp
    val scroll = rememberScrollState(remember { if ((kind?.ordinal ?: 0) > 3) Int.MAX_VALUE else 0 })
    Row(
        Modifier
            .offset { IntOffset(start.roundToInt(), (stage.dock - 28 * dp).roundToInt()) }
            .width(Dp((end - start) / dp)).height(56.dp)
            .graphicsLayer {
                alpha = smooth(.35f, .8f, stage.motion.look)
                compositingStrategy = CompositingStrategy.Offscreen
            }
            .drawWithContent {
                drawContent()
                // It goes on past both ends.
                val edge = 22 * density / size.width
                val before = if (scroll.value > 0) Color.Transparent else Color.Black
                val after = if (scroll.value < scroll.maxValue) Color.Transparent else Color.Black
                drawRect(Brush.horizontalGradient(0f to before, edge to Color.Black, 1 - edge to Color.Black, 1f to after), blendMode = BlendMode.DstIn)
            }
            .horizontalScroll(scroll).padding(start = 12.dp, end = 4.dp),
        Arrangement.Start, Alignment.CenterVertically,
    ) {
        for (it in if (pictures.past.isEmpty()) Style.entries else listOf(null) + Style.entries) {
            val on by animateFloatAsState(if (it == kind) 1f else 0f, spring(.8f, 600f))
            BasicText(
                it?.name ?: "Earlier",
                Modifier.semantics { selected = it == kind }.clickable(null, null, role = Role.Tab) {
                    feel.press()
                    kind = it
                }.fillMaxHeight().padding(horizontal = 8.dp).wrapContentHeight(),
                Body.copy(fontWeight = FontWeight.SemiBold), color = { lerp(palette.quiet, palette.ink, on.coerceIn(0f, 1f)) },
            )
        }
    }
    Other("Clock", stage, palette, clock) { clock(it) }
    Finish(stage, palette, fitting.keep)
}

/** A wallpaper to choose, drawn at a place and a size. The one that hangs is smaller, with a ring round it. */
@OptIn(ExperimentalFoundationApi::class)
@Composable
private fun Tile(says: String, hangs: Boolean, palette: Palette, modifier: Modifier, hold: () -> Unit, tap: () -> Unit, draw: DrawScope.(Offset, Float) -> Unit) {
    val feel = LocalFeel.current
    val on by animateFloatAsState(if (hangs) 1f else 0f, spring(.6f, 600f))
    Canvas(
        modifier.semantics { contentDescription = says; selected = hangs }.combinedClickable(null, null, role = Role.RadioButton, onLongClick = hold) {
            feel.press()
            tap()
        },
    ) {
        val at = center + Offset(0f, 1.5f * density)
        draw(at, (42 - 4 * on) * density)
        if (on <= .01f) return@Canvas
        val ring = 47 * density
        drawRoundRect(palette.text, at - Offset(ring / 2, ring / 2), Size(ring, ring), CornerRadius(ring * .32f), Stroke(2 * density), alpha = on.coerceIn(0f, 1f))
    }
}

/** A roof on three pillars. */
private fun DrawScope.museum(at: Offset, colour: Color) {
    val r = 9 * density
    drawPath(Path().apply { moveTo(at.x - r, at.y - r * .25f); lineTo(at.x, at.y - r); lineTo(at.x + r, at.y - r * .25f); close() }, colour)
    for (side in -1..1) drawLine(colour, at + Offset(side * r * .6f, 0f), at + Offset(side * r * .6f, r * .55f), 2.2f * density)
    drawLine(colour, at + Offset(-r, r * .85f), at + Offset(r, r * .85f), 2.2f * density)
}

private fun card(from: Offset, side: Float) = Path().apply { addRoundRect(RoundRect(from.x, from.y, from.x + side, from.y + side, CornerRadius(side * .31f))) }

private const val HIGHSMITH = "Carol M. Highsmith, Library of Congress"
private const val CLEVELAND = "Cleveland Museum of Art"
private const val NASA = "NASA"

/** What they all have in common: [ok] is a colour by lightness, strength and hue, u the place seen from the top left where the screen is 1 wide, c the colour and near how near it is. */
const val START = """
uniform float2 size;
uniform float dark;
uniform float only;
float rnd(float2 p){
    p=fract(p*float2(.1031,.1030));
    p+=dot(p,p.yx+33.33);
    return fract((p.x+p.y)*p.x);
}
float hill(float2 p){
    float2 i=floor(p),f=fract(p);
    f=f*f*(3.0-2.0*f);
    return mix(mix(rnd(i),rnd(i+float2(1,0)),f.x),mix(rnd(i+float2(0,1)),rnd(i+float2(1,1)),f.x),f.y);
}
float3 ok(float L,float C,float H){
    H*=0.0174533;
    float a=C*cos(H),b=C*sin(H);
    float3 m=float3(L+.3963378*a+.2158038*b,L-.1055613*a-.0638542*b,L-.0894842*a-1.2914855*b);
    m=m*m*m;
    return float3(4.0767417*m.x-3.3077116*m.y+.2309699*m.z,-1.268438*m.x+2.6097574*m.y-.3413194*m.z,-.0041961*m.x-.7034186*m.y+1.7076147*m.z);
}
float3 lit(float3 c){
    c=clamp(c,0.0,1.0);
    return mix(12.92*c,1.055*pow(c,float3(1.0/2.4))-.055,step(.0031308,c));
}
float3 mesh(float2 u,float4 h,float L0,float L1,float C){
    float2 w=u+.22*float2(sin(u.y*2.3+.6),sin(u.x*3.1+1.7));
    float a=1.0/(.03+dot(w-float2(.1,.25),w-float2(.1,.25))),b=1.0/(.03+dot(w-float2(1.0,.7),w-float2(1.0,.7))),c=1.0/(.03+dot(w-float2(.05,1.4),w-float2(.05,1.4))),d=1.0/(.03+dot(w-float2(.85,1.95),w-float2(.85,1.95)));
    a*=a;
    b*=b;
    c*=c;
    d*=d;
    return (ok(L0,C,h.x)*a+ok(mix(L0,L1,.4),C,h.y)*b+ok(mix(L0,L1,.7),C,h.z)*c+ok(L1,C,h.w)*d)/(a+b+c+d);
}
half4 main(float2 p){
    float2 u=p/size.x;
    float tall=size.y/size.x;
    float px=1.0/size.x;
    float3 c=float3(0.0);
    float near=0.0;
"""
const val END = """
    if (only > 0.5) return half4(half3(half(near)), 1.0);
    // A little grain, or the smooth parts would show steps.
    c = lit(c) + (rnd(p + .5) - .5) / 170.0;
    return half4(half3(clamp(c, 0.0, 1.0)), 1.0);
}
"""

private const val SILK_CODE = """
float2 q=u*1.5;
q+=.35*float2(sin(q.y*2.1+1.0),sin(q.x*1.7));
float2 e=float2(.004,0.0);
float a=sin(q.x*3.0+q.y*4.5+2.2*sin(q.y*1.3-q.x*.8));
float b=sin((q.x+e.x)*3.0+q.y*4.5+2.2*sin(q.y*1.3-(q.x+e.x)*.8));
float s=clamp((b-a)/e.x*.16+.5,0.0,1.0);
c=mix(ok(mix(.62,.10,dark),mix(.12,.05,dark),265.0),ok(mix(.95,.60,dark),mix(.03,.17,dark),mix(250.0,285.0,s)),s*s*(3.0-2.0*s));
"""

private const val LINES_CODE = """
float2 q=u*1.35+4.0;
float a=hill(q)+.45*hill(q*2.1+7.0);
float g=abs(hill(q+float2(px,0))+.45*hill((q+float2(px,0))*2.1+7.0)-a)+abs(hill(q+float2(0,px))+.45*hill((q+float2(0,px))*2.1+7.0)-a);
float t=a*17.0;
float d=abs(fract(t)-.5);
float w=max(g*17.0/1.35,.0005)*(size.x/411.0)*.75;
float l=smoothstep(w*1.6,w*.6,d);
float3 bg=ok(mix(.95,.15,dark),.02,150.0);
c=mix(bg,ok(mix(.55,.70,dark),.12,mix(150.0,190.0,a)),l*.85);
"""

private const val TILES_CODE = """
float n=4.0;
float2 q=u*n;
q.y-=fract(tall*n*.5);
float2 i=floor(q),f=fract(q);
float k=rnd(i+3.0),m=rnd(i+17.0),z=rnd(i+29.0);
if(m>.5)f.x=1.0-f.x;
if(z>.5)f.y=1.0-f.y;
float d=k<.55?length(f)-1.0:k<.8?length(f-float2(.5,0.0))-.5:length(f-.5)-.32;
float a=smoothstep(n*px,-n*px,d);
float h1=k<.3?25.0:k<.6?255.0:k<.8?85.0:350.0;
c=mix(ok(mix(.94,.20,dark),.015,80.0),ok(h1==85.0?.84:.62,h1==85.0?.15:.19,h1)*mix(1.0,.72,dark),a);
"""

private const val DUSK_CODE = """
c=mesh(u,float4(285.0,350.0,30.0,60.0),mix(.80,.24,dark),mix(.86,.52,dark),mix(.11,.13,dark));
"""

private const val BANDS_CODE = """
float t=u.y/tall*7.0+.35*sin(u.x*3.0+.8);
float i=floor(t);
float f=t-i;
c=ok(mix(.80,.42,dark)-.03*i*dark,mix(.13,.14,dark),mod(20.0+i*48.0,360.0));
c*=1.0-.22*smoothstep(.30,0.0,f);
// Each lies on the next.
near=1.0-(i+1.0)/9.0;
"""

private const val REEDS_CODE = """
float n=11.0;
float k=fract(u.x*n)-.5;
float2 q=float2((floor(u.x*n)+.5)/n+k*-.32,u.y+.05*k);
c=mesh(q,float4(200.0,150.0,265.0,320.0),mix(.84,.22,dark),mix(.76,.60,dark),mix(.10,.14,dark));
c*=1.0+.30*k-.35*smoothstep(.40,.5,abs(k));
"""

private const val DUNES_CODE = """
c=mix(ok(mix(.90,.20,dark),mix(.05,.06,dark),mix(60.0,285.0,dark)),ok(mix(.95,.42,dark),mix(.05,.10,dark),mix(80.0,330.0,dark)),u.y/tall*1.6);
float s=length(u-float2(.68,tall*.34))-.10;
c=mix(c,ok(mix(.99,.93,dark),.03,85.0),smoothstep(px,-px,s));
for(int i=0;i<5;i++){
    float k=float(i);
    float y=tall*(.47+.115*k)+(.05+.02*k)*sin(u.x*(2.2+.5*k)+k*2.1)+.03*sin(u.x*5.0+k);
    float g=smoothstep(0.0,.5,u.y-y);
    c=mix(c,ok(mix(.84-.085*k,.36-.055*k,dark)+.05*g,mix(.07+.02*k,.08-.008*k,dark),mix(55.0-7.0*k,320.0-10.0*k,dark)),smoothstep(px,-px,y-u.y));
    near=mix(near,.2*k+.2,smoothstep(px,-px,y-u.y));
}
"""

private const val SUN_CODE = """
float3 g=ok(mix(.93,.16,dark),mix(.03,.03,dark),40.0);
float d=length(u-float2(.5,tall*.46))-.33;
float f=smoothstep(tall*.46+.33,tall*.46-.30,u.y);
c=mix(g,mix(g,ok(mix(.70,.68,dark),.20,mix(28.0,50.0,f)),f),smoothstep(px,-px,d));
near=smoothstep(px,-px,d);
"""

private const val FOLD_CODE = """
float3 a=ok(mix(.86,.24,dark),mix(.06,.05,dark),165.0);
float s=0.0;
float2 n1=normalize(float2(.55,1.0)),n2=normalize(float2(-.9,.7));
float d1=dot(u,n1)-1.05,d2=dot(u,n2)-.55;
s+=d1>0.0?-.16*exp(-d1*2.2):.05*exp(d1*3.0);
s+=d2>0.0?.07*exp(-d2*2.5):-.12*exp(d2*2.6);
c=a*(1.0+s*mix(1.6,2.6,dark));
"""
