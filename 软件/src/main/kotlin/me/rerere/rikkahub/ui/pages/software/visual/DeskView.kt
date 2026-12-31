package me.rerere.rikkahub.ui.pages.software.visual

import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.tween
import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.core.snap
import androidx.compose.animation.core.spring
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectDragGestures
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.TextButton
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.clipRect
import androidx.compose.ui.graphics.lerp
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.window.DialogWindowProvider
import androidx.core.view.WindowCompat
import kotlinx.coroutines.launch
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import kotlin.math.*

/** A tabletop seen from a movable eye. Camera drag is local; opening the paper uses the actual task route. */
@Composable
internal fun DeskView(titles: List<String>, count: Int, launchBounds: Rect, initialPose: SectionPose, skyTime: Float, close: () -> Unit, open: () -> Unit) {
    val still = Infoset.env.let { it.lowGpu || it.reducedMotion || it.thermalSevere }
    val type = Infoset.type
    val palette = Infoset.palette
    val night = palette.night
    val paper = if (night) Color(0xFFDCD8C9) else Color(0xFFFFF8EA)
    val ink = Color(0xFF302D2B)
    var eye by remember { mutableStateOf(Offset.Zero) }
    var held by remember { mutableStateOf(false) }
    val yaw by animateFloatAsState(eye.x, if (held || still) snap() else spring(.78f, 135f), label = "桌面转向")
    val pitch by animateFloatAsState(eye.y, if (held || still) snap() else spring(.78f, 135f), label = "桌面俯仰")
    val mesh = remember { Path() }
    val flight = remember { Animatable(if (still) 1f else 0f) }
    val scope = rememberCoroutineScope()
    var leaving by remember { mutableStateOf(false) }
    LaunchedEffect(still) {
        if (still) flight.snapTo(1f) else flight.animateTo(1f, tween(840, easing = FastOutSlowInEasing))
    }
    fun retreat() {
        if (leaving) return
        leaving = true
        scope.launch {
            eye = Offset.Zero
            if (!still) flight.animateTo(0f, tween(840, easing = FastOutSlowInEasing))
            close()
        }
    }
    Dialog(::retreat, properties = DialogProperties(usePlatformDefaultWidth = false,
        decorFitsSystemWindows = false, dismissOnClickOutside = false)) {
        val window = (LocalView.current.parent as? DialogWindowProvider)?.window
        SideEffect {
            window?.let {
                it.setDimAmount(0f)
                it.setWindowAnimations(0)
                it.statusBarColor = android.graphics.Color.TRANSPARENT
                it.navigationBarColor = android.graphics.Color.TRANSPARENT
                WindowCompat.getInsetsController(it, it.decorView).apply {
                    isAppearanceLightStatusBars = !night
                    isAppearanceLightNavigationBars = !night
                }
            }
        }
        Box(Modifier.fillMaxSize().testTag("habitat.desk.scene")
            .pointerInput(still, leaving) {
                if (!still && !leaving) detectDragGestures(onDragStart = { held = true },
                    onDragCancel = { held = false; eye = Offset.Zero },
                    onDragEnd = { held = false; eye = Offset.Zero }) { change, delta ->
                    change.consume()
                    eye = Offset((eye.x + delta.x / size.width * 1.7f).coerceIn(-.52f, .52f),
                        (eye.y + delta.y / size.height).coerceIn(-.25f, .25f))
                }
            }) {
            Canvas(Modifier.fillMaxSize()) {
                val launch = launchBounds.takeIf { it.width > 0f && it.height > 0f }
                    ?: Rect(0f, size.height*.12f, size.width, size.height*.48f)
                val f = flight.value
                val inset = Rect(launch.left*(1f-f), launch.top*(1f-f),
                    launch.right+(size.width-launch.right)*f, launch.bottom+(size.height-launch.bottom)*f)
                val initialScale = roomScale(launch.width,launch.height)
                val finalScale = minOf(size.width*.57f,size.height*.45f)
                val origin = Offset(launch.center.x, launch.top+launch.height*.70f)
                val target = origin + (center-origin)*f
                clipRect(inset.left,inset.top,inset.right,inset.bottom) {
                    AtelierPerspective(
                        night = night, still = still, mesh = mesh,
                        origin = target, scale = initialScale+(finalScale-initialScale)*f,
                        yaw = atelierYaw(initialPose)*(1f-f)+yaw*f,
                        tilt = atelierTilt(initialPose)*(1f-f)+(.88f+pitch)*f, near = f, skyTime = skyTime,
                    )
                }
            }
            if (flight.value > .52f) Column(Modifier.align(Alignment.Center).fillMaxWidth(.68f).widthIn(max = 440.dp)
                .heightIn(max = 360.dp).graphicsLayer {
                    val reveal = ((flight.value-.52f)/.48f).coerceIn(0f,1f)
                    alpha = reveal
                    scaleX = .55f+.45f*reveal
                    scaleY = .55f+.45f*reveal
                    rotationX = -12f + pitch * 35f
                    rotationY = -yaw * 42f
                    rotationZ = -4f + yaw * 20f
                    cameraDistance = 11f * density
                    shadowElevation = 16.dp.toPx()
                    shape = RoundedCornerShape(6.dp)
                    clip = true
                }.background(Brush.linearGradient(listOf(paper, if (night) Color(0xFFD0C6AE) else Color(0xFFF3E4CD))))
                .testTag("habitat.desk.tasks").clickable(enabled = flight.value >= .98f && !leaving, role = Role.Button, onClickLabel = "打开待办", onClick = open)
                .verticalScroll(rememberScrollState()).padding(20.dp), verticalArrangement = Arrangement.spacedBy(13.dp)) {
                IText("待办 · " + count, type.section, color = ink)
                if (count == 0) IText("暂无待办", type.body, color = ink)
                titles.take(4).forEach {
                    Box(Modifier.fillMaxWidth().height(1.dp).background(ink.copy(.18f)))
                    IText(it, type.body, color = ink, maxLines = 2, overflow = TextOverflow.Ellipsis)
                }
                IText("翻开待办", type.action, color = Color(0xFF344A70))
            }
            if (flight.value >= .86f && !leaving) TextButton(onClick = ::retreat, modifier = Modifier.align(Alignment.TopEnd).safeDrawingPadding().padding(12.dp)) {
                IText("回到栖所", type.action, color = if (night) paper else ink)
            }
        }
    }
}

/** Shared perspective pass used by the workroom and the full-screen desk flight.
 * The eye moves from the cut-away section to the tabletop; geometry stays fixed. */
internal fun roomScale(width: Float, height: Float) = minOf(width*.195f,height*.45f)
internal fun atelierYaw(pose: SectionPose) = pose.pan.coerceIn(-1f,1f)*.12f
internal fun atelierTilt(pose: SectionPose) = .12f+pose.rise.coerceIn(-1f,1f)*.08f

internal fun DrawScope.AtelierPerspective(
    night: Boolean, still: Boolean, mesh: Path, origin: Offset, scale: Float,
    yaw: Float, tilt: Float, near: Float, skyTime: Float,
) {
    val paper = if (night) Color(0xFFDCD8C9) else Color(0xFFFFF8EA)
    val ink = Color(0xFF302D2B)
    val backdrop = if (night) Color(0xFF171B23) else Color(0xFFD9D4C8)
    val tabletop = if (night) Color(0xFF575052) else Color(0xFFD0C3AD)
    val shade = if (night) Color(0xFF25242A) else Color(0xFFA99B85)
    val cosy = cos(yaw)
    val siny = sin(yaw)
    val ct = cos(tilt)
    val st = sin(tilt)
    fun at(x: Float, y: Float, z: Float): Offset {
        val d = x * siny + z * cosy
        val distance = 10f - 6.2f*near
        val f = scale * distance / (distance - d * ct - y * st).coerceAtLeast(.50f)
        return origin + Offset(x*cosy-z*siny,d*st-y*ct)*f
    }
    fun face(a: Offset, b: Offset, c: Offset, d: Offset, start: Color, end: Color) {
        mesh.reset()
        mesh.moveTo(a.x, a.y)
        mesh.lineTo(b.x, b.y)
        mesh.lineTo(c.x, c.y)
        mesh.lineTo(d.x, d.y)
        mesh.close()
        drawPath(mesh, Brush.linearGradient(listOf(start, end), a, c))
    }
    val warm = Color(0xFFFFCE90)
    val brass = if (night) Color(0xFF9D8461) else Color(0xFFBAA07C)
    val metal = if (night) Color(0xFF444A4D) else Color(0xFF515C59)
    val metalDark = Color(0xFF242B2D)
    val shadowInk = Color(0xFF211C1B)
    val oak = if (night) Color(0xFF44434A) else Color(0xFFA89A89)
    val lampX = -1.13f
    val lampZ = -1.04f
    val headX = -.82f
    val headZ = -.91f
    val headY = .61f
    val light = at(headX, headY, headZ)
    drawRect(Brush.radialGradient(listOf(
        lerp(if(night) Color(0xff101420) else Color(0xfff3f0eb),
            if (night) Color(0xFF383A37) else Color(0xFFF0E7D5), near),
        lerp(if(night) Color(0xff101420) else Color(0xfff3f0eb), backdrop, near)
    ), light, scale * 2.1f), alpha = near.coerceIn(0f, 1f))

    // Every object, grain ridge and shadow uses the same perspective camera.
    // Paths are recycled; only the small fixed lists of bands vary with quality.
    val curveSteps = if (still) 12 else 24
    fun ellipsePath(cx: Float, y: Float, cz: Float, rx: Float, rz: Float) {
        mesh.reset()
        for (k in 0..curveSteps) {
            val a = k * 2f * PI.toFloat() / curveSteps
            val pt = at(cx+rx*cos(a), y, cz+rz*sin(a))
            if (k == 0) mesh.moveTo(pt.x,pt.y) else mesh.lineTo(pt.x,pt.y)
        }
        mesh.close()
    }
    fun disk(cx: Float, y: Float, cz: Float, rx: Float, rz: Float, color: Color) {
        ellipsePath(cx,y,cz,rx,rz)
        drawPath(mesh,color)
    }
    fun contact(cx: Float, cz: Float, rx: Float, rz: Float) {
        for (i in (if (still) 2 else 4) downTo 1) {
            val spread = i*.028f
            disk(cx+spread*.4f,.004f,cz+spread*.5f,rx+spread,rz+spread,
                shadowInk.copy(if (night) .14f else .095f))
        }
    }

    // The cut-away room and tabletop inhabit the exact same coordinates, even during flight.
        // Dark sidewall, plaster, tiled floor and window use the approved atelier materials.
        val plaster = if (night) Color(0xff343943) else Color(0xffe6e0d5)
        val floor = if (night) Color(0xff45444b) else Color(0xffe1d9c7)
        val trim = if (night) Color(0xff30323a) else Color(0xff575756)
        // Match the adopted cut-away composition: whole framed opening
        // inside the card, roof peak at the top, no empty beige margin.
        val roomX = 1.96f
        val roomBack = -1.72f
        val roomFront = 1.64f
        val floorY = -.55f
        val ceiling = 1.70f
        run {
            face(at(-roomX, floorY, roomBack), at(roomX, floorY, roomBack),
                at(roomX, ceiling, roomBack), at(-roomX, ceiling, roomBack), plaster, lerp(plaster, trim, .18f))
            face(at(-roomX, floorY, roomFront), at(roomX, floorY, roomFront),
                at(roomX, floorY, roomBack), at(-roomX, floorY, roomBack), floor, lerp(floor, trim, .22f))
            face(at(-roomX, floorY, roomFront), at(-roomX, floorY, roomBack),
                at(-roomX, ceiling, roomBack), at(-roomX, ceiling, roomFront), plaster, lerp(plaster, trim,.13f))
            face(at(roomX, floorY, roomBack), at(roomX, floorY, roomFront),
                at(roomX, ceiling, roomFront), at(roomX, ceiling, roomBack), trim, lerp(trim, plaster,.16f))
            // Roof, section edges, floor tile joints.
            face(at(-roomX,ceiling,roomFront),at(0f,ceiling+.27f,roomFront),
                at(roomX,ceiling,roomFront),at(roomX,ceiling,roomFront),plaster,trim)
            drawLine(trim, at(-roomX,ceiling,roomFront),at(0f,ceiling+.27f,roomFront),density*2f)
            drawLine(brass, at(0f,ceiling+.27f,roomFront),at(roomX,ceiling,roomFront),density*1.5f)
            // The room retains a physical front rim and visible wall panels.
            val frameWidth = density * 4.2f
            drawLine(trim, at(-roomX,ceiling,roomFront), at(roomX,ceiling,roomFront), frameWidth)
            drawLine(trim, at(-roomX,floorY,roomFront), at(-roomX,ceiling,roomFront), frameWidth)
            drawLine(trim, at(roomX,floorY,roomFront), at(roomX,ceiling,roomFront), frameWidth)
            drawLine(trim, at(-roomX,floorY,roomFront), at(roomX,floorY,roomFront), frameWidth)
            val panelTop = .31f
            val panelZ = roomBack + .007f
            val panel = if (night) Color(0xff535158) else Color(0xffc4bcae)
            face(at(-roomX,floorY,panelZ),at(roomX,floorY,panelZ),at(roomX,panelTop,panelZ),at(-roomX,panelTop,panelZ),
                panel,lerp(panel,trim,.13f))
            for(i in 0..10) {
                val x = -roomX+roomX*2*i/10f
                drawLine(trim.copy(.18f),at(x,floorY,panelZ+.001f),at(x,panelTop,panelZ+.001f),density*.7f)
            }
            for(i in 1..4) {
                val z = roomBack+(roomFront-roomBack)*i/5
                for(x in listOf(-roomX+.002f,roomX-.002f))
                    drawLine(trim.copy(.15f), at(x,floorY,z), at(x,ceiling,z), density*.6f)
            }
            for(i in 0..10) {
                val x = -roomX+roomX*2*i/10f
                drawLine(trim.copy(.19f),at(x,floorY,roomBack),at(x,floorY,roomFront),density*.6f)
            }
            for(i in 0..5) {
                val z = roomBack+(roomFront-roomBack)*i/5
                drawLine(trim.copy(.2f),at(-roomX,floorY,z),at(roomX,floorY,z),density*.6f)
            }
            // Generous four-pane window and distinct light rays are fixed
            // in the same room coordinates; the camera never swaps scenery.
            val z = roomBack+.012f
            val wl = .10f
            val wr = 1.85f
            val wb = .21f
            val wt = 1.45f
            val light = lerp(Color(0xffa5cdff), Color(0xffffe9b6), dayLight(skyTime))
            face(at(wl-.043f,wb-.043f,z),at(wr+.043f,wb-.043f,z),at(wr+.043f,wt+.043f,z),at(wl-.043f,wt+.043f,z),
                trim,lerp(trim,oak,.20f))
            face(at(wl,wb,z+.002f),at(wr,wb,z+.002f),at(wr,wt,z+.002f),at(wl,wt,z+.002f),
                lerp(Color(0xff2d3b60),Color(0xffbcd7eb),dayLight(skyTime)),
                lerp(Color(0xff14243f),Color(0xff7eadd7),dayLight(skyTime)))
            val moon = at(1.48f,.66f+.46f*skyTrack(skyTime),z+.004f)
            drawCircle(lerp(Color(0xffeeeaf4),Color(0xfffff4cb),dayLight(skyTime)),scale*.112f,moon)
            val span = (wr-wl)/4f
            for(i in 0..3) {
                val x = wl+i*span
                face(at(x,wb,z+.005f),at(x+span,wb,z+.005f),
                    at(x+span*.73f,wb+.09f+(i%2)*.07f,z+.005f),
                    at(x+span*.24f,wb+.15f,z+.005f),Color(0xff828796),Color(0xff677b98))
            }
            listOf(wl,(wl+wr)*.5f,wr).forEach { x ->
                drawLine(trim,at(x,wb,z+.02f),at(x,wt,z+.02f),scale*.023f)
            }
            listOf(wb,(wb+wt)*.5f,wt).forEach { y ->
                drawLine(trim,at(wl,y,z+.02f),at(wr,y,z+.02f),scale*.023f)
            }
            face(at(wl,wt,z+.023f),at(wr,wb,z+.023f),at(wl,wb,z+.023f),at(wl,wb,z+.023f),
                Color.White.copy(.18f),Color.Transparent)
            for(i in 0..6) {
                val x = -1.57f + .20f*i
                val tint = listOf(Color(0xff365466),Color(0xff984f3f),Color(0xffcaa777),Color(0xff363049))[i%4]
                face(at(x,.83f,z+.02f),at(x+.14f,.83f,z+.02f),at(x+.14f,1.13f+.04f*(i%3),z+.02f),
                    at(x,1.13f+.04f*(i%3),z+.02f),tint,lerp(tint,trim,.25f))
            }
            face(at(-1.66f,.81f,z+.2f),at(-.12f,.81f,z+.2f),at(-.12f,.84f,z),at(-1.66f,.84f,z),oak,shade)
            // Diagonal, projected illumination and jamb shadows, not a
            // foreground overlay detached from the floor and furniture.
            face(at(wl,wt,z+.028f),at(wr,wb,z+.028f),at(.16f,floorY+.004f,roomFront),
                at(-1.56f,floorY+.004f,roomFront),light.copy(if (night) .22f else .42f),Color.Transparent)
            for(i in 0..2) {
                val x = wl+(wr-wl)*i/2f
                val tip = -1.55f+i*.78f
                drawLine(trim.copy(.16f),at(x,wb,z+.028f),at(tip,floorY+.006f,roomFront),density*1.6f)
            }
            for(i in 0..2) {
                val x = wl+i*.55f
                face(at(x,floorY+.004f,roomBack),at(x+.29f,floorY+.004f,roomBack),
                    at(x-.9f,floorY+.004f,roomFront),at(x-1.19f,floorY+.004f,roomFront),
                    light.copy(.30f),Color.Transparent)
            }
            // Desk legs and floor shadow are fixed below the board.
            disk(0f,floorY+.005f,-.1f,1.53f,.90f,shadowInk.copy(.18f))
            for(x in listOf(-1.28f,1.28f)) for(zLeg in listOf(-1.3f,1.1f)) {
                face(at(x-.045f,-.12f,zLeg),at(x+.045f,-.12f,zLeg),
                    at(x+.045f,floorY,zLeg),at(x-.045f,floorY,zLeg),oak,shade)
            }
        }

        // The board is thick: the visible end changes with the eye, not a
    // wallpaper-sized rectangle. A bevel catches light before the end grain.
    val sideX = if (yaw > 0f) 1.5f else -1.5f
    face(at(sideX,0f,-1.53f), at(sideX,0f,1.27f), at(sideX,-.13f,1.27f),
        at(sideX,-.13f,-1.53f), oak, shade)
    face(at(-1.5f, 0f, 1.27f), at(1.5f, 0f, 1.27f), at(1.5f, -.13f, 1.27f),
        at(-1.5f, -.13f, 1.27f), oak, shade)
    for (i in 1..(if (still) 5 else 10)) {
        mesh.reset()
        val base = -.008f-i*.010f
        for (k in 0..curveSteps) {
            val x = -1.5f + 3f*k/curveSteps
            val y = (base + .009f*sin(x*4.1f+i*.63f) +
                .005f*sin(x*10f+i*.28f)).coerceIn(-.128f,-.002f)
            val pt = at(x,y,1.271f)
            if(k==0) mesh.moveTo(pt.x,pt.y) else mesh.lineTo(pt.x,pt.y)
        }
        drawPath(mesh, shadowInk.copy(if (i%3==0) .21f else .11f), style=Stroke(density*.65f))
    }
    face(at(-1.5f, 0f, -1.53f), at(1.5f, 0f, -1.53f), at(1.5f, 0f, 1.27f),
        at(-1.5f, 0f, 1.27f), tabletop, shade)
    // Lengthwise wood fibres bend around two natural knots. Imperfect
    // spacing and subtle tonal depth keep the centre visually quiet.
    val grainCount = if (still) 20 else 48
    for (i in 0 until grainCount) {
        mesh.reset()
        val z0 = -1.48f + (2.70f/grainCount) * (i+.25f+.16f*sin(i*1.37f))
        for (k in 0..curveSteps) {
            val x = -1.5f + 3f*k/curveSteps
            var z = z0 + .018f*sin(x*3.7f+i*.51f) + .012f*sin(x*7.2f+i*.29f)
            val d = z0-.61f
            z += if (d < 0f) -.10f*exp(-7f*(x+.77f).pow(2)-32f*d*d)
                else .10f*exp(-7f*(x+.77f).pow(2)-32f*d*d)
            z = z.coerceIn(-1.529f,1.269f)
            val pt = at(x,.001f,z)
            if(k==0) mesh.moveTo(pt.x,pt.y) else mesh.lineTo(pt.x,pt.y)
        }
        val tone = if (i%5==0) shadowInk.copy(.16f)
            else if (i%3==0) Color.White.copy(.12f)
            else shadowInk.copy(.07f)
        drawPath(mesh,tone,style=Stroke(density*(.48f+.32f*abs(sin(i*2.17f)))))
    }
    if(!still) {
        for(i in 0..4) {
            ellipsePath(-.77f,.002f,.61f,.05f+i*.042f,.021f+i*.015f)
            drawPath(mesh, shadowInk.copy(.15f-i*.018f), style=Stroke(density*.68f))
        }
        disk(-.77f,.003f,.61f,.025f,.014f,shadowInk.copy(.24f))
    }
    drawLine(lerp(oak,Color.White,.50f).copy(.54f),
        at(-1.5f,0f,1.271f), at(1.5f,0f,1.271f), .9.dp.toPx())
    // Feathered window projections. The window light never lies over
    // the lamp or books: their contact shadows are rendered afterwards.
    for (i in 0..1) {
        val x = -.1f + i*.72f
        for(j in (if(still) 1 else 4) downTo 1) {
            val f = j*.035f
            face(at(x-f,.003f,-1.48f), at(x+.39f+f,.003f,-1.48f),
                at(x-.23f+f,.003f,1.25f), at(x-.65f-f,.003f,1.25f),
                Color(0xFFE9F0ED).copy(if(night) .045f else .07f),
                Color(0xFFFFEAC8).copy(.012f))
        }
    }

    // The lamp falls on the wood at the head's ground projection, not
    // as a face-aligned halo over unrelated objects.
    for (i in (if (still) 4 else 9) downTo 1) {
        val u = i/9f
        disk(headX+.08f,.005f,headZ+.20f,.18f+.55f*u,.15f+.47f*u,
            warm.copy(if (night) .038f else .026f))
    }
    contact(lampX, lampZ,.17f,.14f)
    disk(lampX,.012f,lampZ,.18f,.156f,metalDark)
    disk(lampX,.045f,lampZ,.17f,.146f,metal)
    disk(lampX,.048f,lampZ,.136f,.116f,brass.copy(.59f))
    disk(lampX,.051f,lampZ,.10f,.086f,metal)

    // Metal work lamp: offset articulated arm, spindle joints, a
    // flared enamel shade and a real aperture/lip under the shade.
    val base = at(lampX,.055f,lampZ)
    val elbow = at(lampX-.04f,.53f,lampZ-.04f)
    val neck = at(headX,headY+.04f,headZ)
    fun rod(a: Offset,b: Offset,width: Float) {
        val tangent = b-a
        val n = Offset(-tangent.y,tangent.x) *
            (1f/tangent.getDistance().coerceAtLeast(1f))
        drawLine(metalDark,a,b,width,StrokeCap.Round)
        drawLine(brass,a+n*width*.10f,b+n*width*.10f,width*.55f,StrokeCap.Round)
        drawLine(Color.White.copy(.55f),a-n*width*.22f,b-n*width*.22f,
            width*.12f,StrokeCap.Round)
    }
    rod(base,elbow,scale*.029f)
    rod(elbow,neck,scale*.026f)
    drawCircle(metalDark,scale*.034f,elbow)
    drawCircle(brass,scale*.024f,elbow)
    drawCircle(metalDark,scale*.010f,elbow)
    // A segmented cone is a tiny convex solid. Rendering only the
    // near half of the panels prevents bright rear facets bleeding through.
    val sectors = if(still) 10 else 18
    disk(headX,headY-.043f,headZ,.175f,.175f,Color(0xFFF1C994))
    disk(headX,headY-.045f,headZ,.085f,.085f,Color(0xFFFFE9B5))
    for (i in 0 until sectors) {
        val a = i*2f*PI.toFloat()/sectors
        val b = (i+1)*2f*PI.toFloat()/sectors
        val mid = (a+b)*.5f
        // azimuth dot with camera ground direction
        if (sin(mid)*cosy+cos(mid)*siny < -.04f) continue
        val reflect = (.34f+.45f*abs(cos(mid*.85f-.7f))).coerceIn(0f,1f)
        val topColor = lerp(metalDark,metal,reflect)
        val lipColor = lerp(metal,brass,.13f+.24f*abs(cos(mid)))
        face(at(headX+.052f*cos(a),headY+.13f,headZ+.052f*sin(a)),
            at(headX+.052f*cos(b),headY+.13f,headZ+.052f*sin(b)),
            at(headX+.19f*cos(b),headY-.04f,headZ+.19f*sin(b)),
            at(headX+.19f*cos(a),headY-.04f,headZ+.19f*sin(a)),topColor,lipColor)
    }
    disk(headX,headY+.13f,headZ,.054f,.054f,metal)
    ellipsePath(headX,headY-.04f,headZ,.19f,.19f)
    drawPath(mesh, brass, style=Stroke(scale*.012f))

    // Two bound volumes: covers overhang the page block, with a
    // rounded spine, page grain and narrow boards. No invented titles.
    val bookX = .60f
    val bookZ = -1.29f
    contact(bookX+.27f,bookZ+.36f,.36f,.44f)
    val covers = listOf(Color(0xFF465C66), Color(0xFF706254), Color(0xFF556360))
    for (i in 0..2) {
        val y = .012f+i*.071f
        val x = bookX-i*.035f
        val z = bookZ+i*.015f
        val cover = covers[i]
        val deep = lerp(cover,metalDark,.55f)
        val brim = lerp(cover,Color.White,if(night) .14f else .25f)
        face(at(x,y,z),at(x+.56f,y,z),at(x+.56f,y,z+.73f),
            at(x,y,z+.73f),cover,deep)
        face(at(x+.012f,y+.007f,z+.721f),at(x+.548f,y+.007f,z+.721f),
            at(x+.548f,y+.060f,z+.721f),at(x+.012f,y+.060f,z+.721f),
            paper,Color(0xFFAE9E87))
        val bx = if(yaw>=0f) x+.548f else x+.012f
        face(at(bx,y+.007f,z+.015f),at(bx,y+.007f,z+.721f),
            at(bx,y+.060f,z+.721f),at(bx,y+.060f,z+.015f),
            lerp(paper,deep,.27f),lerp(paper,deep,.18f))
        for(j in 1..(if(still) 3 else 7)) {
            val py = y+.008f+j*.0065f
            drawLine(ink.copy(.19f),at(x+.018f,py,z+.723f),
                at(x+.544f,py,z+.723f),density*.55f)
        }
        face(at(x,y+.069f,z),at(x+.56f,y+.069f,z),at(x+.56f,y+.069f,z+.73f),
            at(x,y+.069f,z+.73f),brim,deep)
        drawLine(brim,at(x,y+.069f,z+.73f),at(x+.56f,y+.069f,z+.73f),density*.8f)
        drawLine(deep.copy(.72f),at(x+.043f,y+.070f,z+.02f),
            at(x+.043f,y+.070f,z+.71f),scale*.007f)
    }

    // Clear water glass, fixed next to the volumes: its ellipse and sides are projected.
    val glassX = 1.30f
    val glassZ = -.09f
    contact(glassX,glassZ,.09f,.09f)
    disk(glassX,.008f,glassZ,.075f,.075f,Color.White.copy(.24f))
    face(at(glassX-.075f,.01f,glassZ),at(glassX+.075f,.01f,glassZ),
        at(glassX+.075f,.25f,glassZ),at(glassX-.075f,.25f,glassZ),
        Color(0xffb0c4c8).copy(.43f),Color.White.copy(.08f))
    ellipsePath(glassX,.25f,glassZ,.075f,.075f)
    drawPath(mesh,Color.White.copy(.77f),style=Stroke(density*.8f))
    // A pen's shadow, barrel, cap ring, clip and tapered metal nib
    // share the table camera instead of a pair of screen-space strokes.
    val penA = at(.72f,.034f,-.34f)
    val penB = at(.87f,.034f,.48f)
    drawLine(shadowInk.copy(.24f),at(.74f,.003f,-.32f),at(.89f,.003f,.52f),
        scale*.049f,StrokeCap.Round)
    val penAxis = penB-penA
    val penLength = penAxis.getDistance().coerceAtLeast(1f)
    val normal = Offset(-penAxis.y,penAxis.x)*(1f/penLength)
    drawLine(metalDark,penA,penB,scale*.038f,StrokeCap.Round)
    drawLine(metal,penA+normal*scale*.004f,penB+normal*scale*.004f,scale*.023f,StrokeCap.Round)
    drawLine(brass,penA+penAxis*.09f-normal*scale*.018f,
        penA+penAxis*.09f+normal*scale*.018f,scale*.008f,StrokeCap.Round)
    drawLine(brass,penA+penAxis*.13f+normal*scale*.016f,
        penA+penAxis*.32f+normal*scale*.016f,scale*.007f,StrokeCap.Round)
    val tip = penB+penAxis*.10f
    mesh.reset()
    mesh.moveTo((penB-normal*scale*.016f).x,(penB-normal*scale*.016f).y)
    mesh.lineTo(tip.x,tip.y)
    mesh.lineTo((penB+normal*scale*.016f).x,(penB+normal*scale*.016f).y)
    mesh.close()
    drawPath(mesh,brass)


}
