package me.rerere.rikkahub.ui.pages.software.visual

import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.*
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.clipRect
import kotlin.math.*

/** A small off-axis model of the house. The cut, the furniture and the back of
 * the room have independent depths. Draw from the back towards the cut; each
 * open solid ends on its rim. No Z sort or offscreen bitmap on every frame. */
internal class SectionRoom(
    private val scope: DrawScope,
    private val p: InfosetPalette,
    private val pose: SectionPose,
    private val path: Path,
) {
    private val w = scope.size.width
    private val h = scope.size.height
    private val d = scope.density
    private val eye = SectionLens(w, h, pose.pan, pose.rise)
    private val deep = min(w * .39f, 196f * d)
    private val dark = Color(0xff121828)
    private val rim = Color(0xffffedd2)
    private val bronze = Color(0xffad815e)
    private val walnut = if (p.night) Color(0xff44434a) else Color(0xffa89a89)
    private val plaster = if (p.night) Color(0xff343943) else Color(0xffe6e0d5)

    private fun plane(r: Rect, z: Float) = Rect(eye.x(r.left,z), eye.y(r.top,z), eye.x(r.right,z), eye.y(r.bottom,z))

    private fun quad(a: Offset, b: Offset, c: Offset, e: Offset, tint: Color) {
        path.reset()
        path.moveTo(a.x, a.y)
        path.lineTo(b.x, b.y)
        path.lineTo(c.x, c.y)
        path.lineTo(e.x, e.y)
        path.close()
        scope.drawPath(path, tint)
    }

    /** Visible side faces of a recess or a protruding solid. */
    private fun sides(front: Rect, back: Rect, tint: Color, recess: Boolean) {
        val top = lerp(tint, rim, .42f)
        val shade = lerp(tint, dark, .54f)
        if (recess || back.top < front.top)
            quad(back.topLeft, back.topRight, front.topRight, front.topLeft, if (recess) shade else top)
        if (recess || back.bottom > front.bottom)
            quad(back.bottomLeft, back.bottomRight, front.bottomRight, front.bottomLeft, if (recess) top else shade)
        if (recess || back.left < front.left)
            quad(back.topLeft, front.topLeft, front.bottomLeft, back.bottomLeft, if (recess) tint else shade)
        if (recess || back.right > front.right)
            quad(back.topRight, front.topRight, front.bottomRight, back.bottomRight, if (recess) shade else tint)
    }

    fun solid(r: Rect, z: Float, depth: Float, tint: Color) = with(scope) {
        val face = plane(r, z)
        sides(face, plane(r, z + depth), tint, false)
        drawRect(tint, face.topLeft, face.size)
        drawLine(rim.copy(.42f), face.topLeft, face.topRight, .65f*d)
    }

    fun shell(top: Float, workshop: Boolean = false) = with(scope) {
        val l = 12f * d
        val face = Rect(l, top, w-l, h-14f*d)
        val rear = plane(face, deep)
        val base = if (workshop) plaster else lerp(p.base, p.steel, .22f)
        sides(face, rear, base, true)
        drawRect(Brush.verticalGradient(listOf(lerp(base,dark,.46f), base, lerp(base,dark,.37f)),
            rear.top, rear.bottom), rear.topLeft, rear.size)
        val rail = if (workshop) walnut else p.steel
        val floor = face.bottom
        val far = rear.bottom
        repeat(13) { i ->
            val x = face.left + i * face.width / 12f
            drawLine(rail.copy(.44f), Offset(x, floor), Offset(eye.x(x, deep), far), .56f*d)
        }
        repeat(5) { i ->
            val z = deep * i / 5f
            drawLine(rail.copy(.34f), Offset(eye.x(l,z),eye.y(floor,z)),
                Offset(eye.x(w-l,z),eye.y(floor,z)), .5f*d)
        }
        for (x in listOf(l, w-l)) {
            repeat(4) { i ->
                val z = deep * i / 4f
                drawLine(dark.copy(.13f), Offset(eye.x(x,z), eye.y(top,z)),
                    Offset(eye.x(x,z), eye.y(floor,z)), .8f*d)
            }
        }
        val edge = lerp(rail,dark,.45f)
        solid(Rect(l-4*d, top, l, floor), 0f, 8*d, edge)
        solid(Rect(w-l, top, w-l+4*d, floor), 0f, 8*d, edge)
        solid(Rect(l-4*d, floor, w-l+4*d, floor+7*d), 0f, 9*d, edge)
        if (workshop) {
            val ridge = Offset(.5f*w, 4*d)
            quad(face.topLeft, ridge, face.topRight, face.topRight, edge)
            val tip = Offset(ridge.x, ridge.y+6*d)
            quad(face.topLeft, tip, face.topRight, face.topRight, plaster)
            drawLine(bronze, ridge, face.topRight, 1.6f*d)
            val pane = plane(Rect(.54f*w, top+5*d, .924f*w, 165*d), deep)
            val a = pane.left - 6*d
            val b = pane.right + 6*d
            val apron = Rect(rear.left, pane.bottom+6*d, rear.right, far)
            drawRect(walnut.copy(.65f), apron.topLeft, apron.size)
            repeat(20) { i ->
                val px = apron.left + apron.width * i / 20f
                drawLine(dark.copy(.26f), Offset(px,apron.top), Offset(px,apron.bottom), .75f*d)
            }
            drawLine(rim.copy(.45f), apron.topLeft, apron.topRight, d)
            drawRect(dark.copy(.35f), Offset(a, pane.top-2*d), Size(b-a, pane.height+12*d))
        }
    }

    fun cabinet(cab: Rect, slots: Map<Int, HabitatObjectUi>) = with(scope) {
        shell(0f)
        val lip = 2.4f*d
        val oak = lerp(p.steel, walnut, .56f)
        solid(Rect(cab.left-lip, cab.top-lip, cab.right+lip, cab.bottom+lip), 0f, deep*.55f, oak)
        val width = cab.width/4
        val height = cab.height/3
        repeat(12) { i ->
            val x = cab.left+width*(i%4)
            val y = cab.top+height*(i/4)
            val face = Rect(x+lip*.5f,y+lip*.5f,x+width-lip*.5f,y+height-lip*.5f)
            val back = plane(face,deep*.24f)
            val item = slots[i]
            val tint = if (item != null) p.paper else lerp(p.paper,p.steel,.19f)
            clipRect(face.left, face.top, face.right, face.bottom) {
                drawRect(oak,face.topLeft,face.size)
                drawRect(tint,back.topLeft,back.size)
                sides(face, back, lerp(oak,tint,.32f), true)
                drawRect(Brush.verticalGradient(listOf(dark.copy(.2f), Color.Transparent, rim.copy(.07f)),
                    face.top,face.bottom), face.topLeft, face.size)
                if (item != null) {
                    // A glass door in front of the object, not a new or duplicate hit target.
                    // Frosted display glass, inner contact shadow. Colour is reserved
                    // for the currently pressed object in the real Compose hit region.
                    drawRect(p.paper.copy(.68f),face.topLeft,face.size)
                    val u = width*(.5f+.23f*pose.pan)
                    quad(Offset(x+u,y), Offset(x+u+width*.26f,y),Offset(x+u,y+height),
                        Offset(x+u-width*.26f,y+height), Color.White.copy(.12f))
                    drawOval(dark.copy(.12f), Offset(face.left+face.width*.16f,face.bottom-8*d),
                        Size(face.width*.68f,4*d))
                    if (item.favorite) drawLine(p.gold,face.bottomLeft,face.bottomRight,2*d)
                }
            }
            drawLine(rim.copy(.64f), face.bottomLeft, face.bottomRight, .82f*d)
        }
    }

    fun atelier(time: Float, seconds: Float) = with(scope) {
        shell(34*d, workshop = true)
        val desk = h - 72*d
        val win = plane(Rect(.54f*w, 39*d, .924f*w, 165*d), deep)
        val trim = lerp(walnut,dark,.53f)
        val light = lerp(Color(0xffa5cdff), Color(0xffffe9b6), dayLight(time))
        val foot = Rect(.16f*w, desk, .84f*w, desk+5*d)
        val back = plane(foot, .42f*deep)
        observatoryWindow(win, back.top, time, seconds, true)
        // Raking afternoon light: the window throws long, projected bands across
        // wall and floor. The perspective follows the same eye as the jambs.
        val roomFace = Rect(12*d, 34*d, w-12*d, h-14*d)
        clipRect(roomFace.left, roomFace.top, roomFace.right, roomFace.bottom) {
            val ray = Path().apply {
                moveTo(win.left, win.top)
                lineTo(win.right, win.bottom)
                lineTo(w*.52f, roomFace.bottom)
                lineTo(w*.08f, roomFace.bottom)
                close()
            }
            drawPath(ray, Brush.linearGradient(
                listOf(light.copy(if (p.night) .28f else .51f), light.copy(.04f), Color.Transparent),
                win.center, Offset(w*.12f, roomFace.bottom)))
            for (i in 0..2) {
                val a = win.left + win.width * i / 2
                val tip = Offset(w*(.12f+i*.19f), roomFace.bottom)
                drawLine(dark.copy(.14f), Offset(a, win.bottom), tip, 3*d)
            }
        }
        drawRect(trim, win.topLeft, win.size, style=Stroke(3.2f*d))
        drawLine(trim, Offset(win.center.x,win.top), Offset(win.center.x,win.bottom), 2*d)
        drawLine(trim, Offset(win.left,win.center.y), Offset(win.right,win.center.y), 1.25f*d)
        drawLine(rim.copy(.62f), win.bottomLeft, win.bottomRight, 2*d)
        // Books have no labels or selection affordance. They are built into the back wall.
        val shelf = Rect(.105f*w, 96*d, .419f*w, 100*d)
        val shelfZ = deep * .81f
        var x = shelf.left + 5*d
        for (i in 0..10) {
            val thick = (5+i*3%5)*d
            if (x+thick > shelf.right-3*d) break
            val spine = Rect(x, shelf.top - (21+i*5%11)*d, x+thick, shelf.top)
            val ink = when (i%4) {
                0 -> Color(0xff365466)
                1 -> Color(0xff984f3f)
                2 -> Color(0xffcaa777)
                else -> Color(0xff363049)
            }
            solid(spine, shelfZ+3*d, 12*d, ink)
            val cover = plane(spine, shelfZ+3*d)
            drawLine(rim.copy(.69f), cover.bottomLeft-Offset(0f,4*d), cover.bottomRight-Offset(0f,4*d), .8f*d)
            x += thick+.45f*d
        }
        solid(shelf, shelfZ, deep-shelfZ, walnut)
        val ground = h-14*d
        // Cast shadows and back legs precede the desk. The front edge is at z=0.
        drawOval(dark.copy(.22f), Offset(.122f*w,ground-29*d), Size(.74f*w,32*d))
        for (z in listOf(deep*.37f, 0f)) for (sx in listOf(.2f,.8f)) {
            val xx = sx*w
            solid(Rect(xx-3*d,desk+3*d,xx+3*d,ground),z,7*d,if(z>0) trim else walnut)
        }
        solid(foot, 0f, .42f*deep, walnut)
        repeat(8) { i ->
            val z = deep * (.035f + i*.05f)
            drawLine(trim.copy(.18f), Offset(eye.x(foot.left,z), eye.y(desk,z)),
                Offset(eye.x(foot.right,z), eye.y(desk,z)), .44f*d)
        }
        for (px in listOf(win.left, win.center.x)) {
            val x0 = px - .046f*w
            val landing = x0 - .09f*w
            quad(Offset(x0,back.top), Offset(x0+.42f*win.width,back.top),
                Offset(landing+.48f*win.width,desk), Offset(landing,desk), light.copy(.34f))
        }
        drawLine(rim.copy(.76f), foot.topLeft, foot.topRight, .88f*d)
        // Brass gooseneck, enamel shade, warm light cone and a cool rim on water.
        val base = Offset(.24f*w, desk - 4*d)
        val hinge = base + Offset(10*d, -51*d)
        val bulb = base + Offset(30*d,-37*d)
        drawOval(trim, base-Offset(10*d,2*d), Size(20*d,5*d))
        drawLine(trim, base, hinge, 3*d)
        drawLine(bronze, base+Offset(d,0f), hinge+Offset(d,0f), d)
        drawLine(trim, hinge, bulb-Offset(2*d,6*d), 3*d)
        drawCircle(bronze, 3*d, hinge)
        val warm = Color(0xffffc67c)
        quad(bulb-Offset(7*d,0f), bulb+Offset(7*d,0f),
            bulb+Offset(36*d,37*d),bulb+Offset(-17*d,37*d),warm.copy(.28f))
        drawOval(warm.copy(.52f), Offset(bulb.x-16*d, desk-8*d), Size(51*d,7*d))
        halo(bulb, 50*d, warm, .56f+.045f*sin(seconds*TAU/6f))
        drawArc(Color(0xff23414a), 180f, 180f, true, bulb-Offset(10*d,10*d), Size(20*d,20*d))
        drawOval(rim, bulb-Offset(10*d,1.7f*d), Size(20*d,3.4f*d))
        drawCircle(Color.White, 2.3f*d, bulb)
        val glass = Rect(.72f*w, desk-23*d, .72f*w+12*d, desk-4*d)
        drawOval(dark.copy(.28f),glass.bottomLeft-Offset(2*d,2*d),Size(22*d,4*d))
        drawRect(Brush.horizontalGradient(listOf(light.copy(.65f),Color.White.copy(.08f),dark.copy(.26f),
            light.copy(.6f)),glass.left,glass.right),glass.topLeft,glass.size)
        drawOval(light.copy(.52f),Offset(glass.left,glass.center.y)-Offset(0f,1.6f*d),Size(glass.width,3.2f*d))
        drawOval(Color.White.copy(.88f),glass.topLeft-Offset(0f,1.6f*d),Size(glass.width,3.2f*d),style=Stroke(.86f*d))
        val mote = Offset(.5f*w, desk-62*d)
        halo(mote, 18*d, warm,.5f)
        fourStar(mote,4.2f*d,Color.White,glow=warm)
    }
}
