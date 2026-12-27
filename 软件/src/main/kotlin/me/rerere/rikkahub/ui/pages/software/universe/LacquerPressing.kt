package me.rerere.rikkahub.ui.pages.software.universe

import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.drawIntoCanvas
import androidx.compose.ui.graphics.nativeCanvas
import kotlin.math.abs
import kotlin.math.cos
import kotlin.math.max
import kotlin.math.min
import kotlin.math.sin

/**
 * A turned piece of smoked lacquer with a solid chamfer and a milled underside.
 * The galaxy lives in the translucent pressing, NOT on a screen-aligned image. Its tilted
 * surface, edge wall, runout and optical highlights are indexed geometry; stars are
 * subsequently drawn at their own world positions. No memory data or hit regions here.
 */
internal class LacquerPressing(
    private val plane: GalaxyPlane,
    private val night: Boolean,
    private val economy: Boolean,
) {
    private val frame = DiscFrame()
    private val slices = if (economy) 48 else 112
    private val stride = slices + 1
    private val cs = FloatArray(stride) { cos(it * (6.2831855f / slices)) }
    private val sn = FloatArray(stride) { sin(it * (6.2831855f / slices)) }
    // Built as a continuous radial profile. Positive displacement is always on the
    // observer's side; flipping the disc reverses its bevel and keeps the wall solid.
    private val rings = floatArrayOf(.044f,.055f,.082f,.16f,.18f,.50f,.79f,.917f,.938f,.966f,.975f,.975f)
    private val lifts = floatArrayOf(.016f,.025f,.013f,.006f,.008f,.011f,.012f,.012f,.018f,.017f,.008f,-.029f)
    private val vertices = FloatArray(stride * rings.size * 2)
    private val dyes = IntArray(stride * rings.size)
    private val triangles = ShortArray(slices * (rings.size-1) * 6).also { out ->
        var k = 0
        for (r in 0 until rings.lastIndex) for (j in 0 until slices) {
            val a = r * stride + j
            out[k++] = a.toShort(); out[k++] = (a+stride).toShort(); out[k++] = (a+1).toShort()
            out[k++] = (a+1).toShort(); out[k++] = (a+stride).toShort(); out[k++] = (a+1+stride).toShort()
        }
    }
    private val varnish = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = Color.WHITE }
    private val incision = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.STROKE }
    private val spiral = android.graphics.Path()
    private val shell = android.graphics.Path().apply { fillType = android.graphics.Path.FillType.EVEN_ODD }
    private val plain = Paint(Paint.ANTI_ALIAS_FLAG)

    fun draw(scope: DrawScope, camera: UniverseCamera, extent: Float, seconds: Float, reveal: Float) {
        val cx = scope.size.width * .5f
        val cy = scope.size.height * .5f
        val focal = min(cx,cy) * .86f * camera.zoom * 2.75f
        if (reveal <= .001f || focal < 1f || extent <= 0f) return
        frame.update(plane,camera.yaw,camera.pitch,camera.targetX,camera.targetY,camera.targetZ)
        val u = frame.u; val v = frame.v; val n = frame.n; val o = frame.origin
        val sign = if ((2.75f-o[2])*n[2] - o[0]*n[0] - o[1]*n[1] > 0f) 1f else -1f
        val r0 = if (night) 15 else 159
        val g0 = if (night) 22 else 167
        val b0 = if (night) 37 else 178
        val contrast = if (night) 1f else .62f
        val near = abs(n[2])
        val strokeLift = sign * extent * .014f
        // Fixed studio soft-box and strip light; only slight runout modulation rotates.
        // Changing the camera changes the half-vector in the local groove frame.
        val halfU = u[0]*-.47f + u[1]*-.64f + u[2]*.93f
        val halfV = v[0]*-.47f + v[1]*-.64f + v[2]*.93f
        val norm = kotlin.math.sqrt(halfU*halfU+halfV*halfV).coerceAtLeast(.12f)
        for (j in 0..slices) {
            val xx = cs[j]; val zz = sn[j]
            val gx = (u[0]*xx+v[0]*zz)*extent
            val gy = (u[1]*xx+v[1]*zz)*extent
            val gz = (u[2]*xx+v[2]*zz)*extent
            val side = (xx*halfU+zz*halfV)/norm
            val lobe = side*side
            val peak = lobe*lobe*lobe
            val caustic = peak*peak*peak
            val edge = (.52f+.48f*(xx*(-.56f)+zz*(-.82f))).coerceIn(0f,1f)
            for (r in rings.indices) {
                val radius = rings[r]
                val height = lifts[r]*extent*sign
                val z = o[2]+radius*gz+n[2]*height
                // Never feed a triangle straddling the near clipping plane to Canvas.
                if (z >= 2.67f) return
                val w = focal/(2.75f-z)
                val k = r*stride+j
                vertices[k*2] = cx+(o[0]+radius*gx+n[0]*height)*w
                vertices[k*2+1] = cy+(o[1]+radius*gy+n[1]*height)*w
                val glint = contrast*(9f*lobe+28f*peak+49f*caustic)
                val spectral = if (economy) 0f else 12f*peak*sin(radius*25f+xx*4f+sin(seconds*.18f)*.4f)
                val bevel = when(r) {
                    1,8,10 -> 35f+edge*64f
                    0,11 -> -12f
                    9 -> 11f+22f*edge
                    2,3 -> 14f*edge
                    else -> 0f
                }
                val metal = if(r==1 || r==8 || r==10) 1f else 0f
                val a = when(r) {
                    0,1,8,9,10,11 -> 224
                    2,3 -> 145
                    else -> if (night) 170 else 129
                }
                fun chan(value: Float) = value.toInt().coerceIn(0,255)
                dyes[k] = Color.argb((a*reveal).toInt(),chan(r0+glint+bevel+spectral+metal*18f),
                    chan(g0+glint+bevel*.93f),chan(b0+glint+bevel*.82f-spectral))
            }
        }
        scope.drawIntoCanvas {
            val canvas = it.nativeCanvas
            if (canvas.isHardwareAccelerated && android.os.Build.VERSION.SDK_INT < 29) {
                // Older HWUI cannot draw coloured vertices. A projected compound path
                // preserves the spindle hole and both elevations; never rasterise the sky.
                shell.rewind()
                for (r in intArrayOf(10,0)) {
                    val first = 2*r*stride
                    shell.moveTo(vertices[first],vertices[first+1])
                    for (j in 1..slices) {
                        val k=first+j*2
                        shell.lineTo(vertices[k],vertices[k+1])
                    }
                    shell.close()
                }
                plain.color = Color.argb((150*reveal).toInt(),r0,g0,b0)
                canvas.drawPath(shell,plain)
            } else canvas.drawVertices(Canvas.VertexMode.TRIANGLES,vertices.size,vertices,0,
                null,0,dyes,0,triangles,0,triangles.size,varnish)
            if (near < .13f) return@drawIntoCanvas
            // Continuous lead-in/lead-out grooves; angular sampling tracks the screen
            // budget. Break at the centre runout instead of packing aliased fine lines.
            val grooves = if(economy) 5 else 21
            val density = scope.density
            incision.strokeWidth = max(.58f,density*.40f)
            for (line in 0..grooves) {
                val r = if (line==0) .105f else .23f+line*(.655f/grooves)
                if (r*focal*extent/2.75f < 8f*density) continue
                spiral.rewind()
                for(j in 0..slices) {
                    val radius = r + (if(line==0 || economy) 0f else .0028f*sin(2f*cs[j]+sn[j]+seconds*.15f))
                    val x=radius*extent*cs[j]; val y=radius*extent*sn[j]
                    val z=o[2]+u[2]*x+v[2]*y+n[2]*strokeLift
                    val w=focal/(2.75f-z).coerceAtLeast(.08f)
                    val px=cx+(o[0]+u[0]*x+v[0]*y+n[0]*strokeLift)*w
                    val py=cy+(o[1]+u[1]*x+v[1]*y+n[1]*strokeLift)*w
                    if(j==0) spiral.moveTo(px,py) else spiral.lineTo(px,py)
                }
                val alpha = if(line==0 || line==grooves) 103 else if(line%4==0) 57 else 27
                incision.color = if(night) Color.argb((alpha*reveal).toInt(),183,198,210) else Color.argb((alpha*reveal).toInt(),52,56,79)
                canvas.drawPath(spiral,incision)
            }
        }
    }
}
