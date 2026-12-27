package me.rerere.rikkahub.ui.pages.software.universe

import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.drawscope.DrawScope
import kotlin.math.abs
import kotlin.math.cos
import kotlin.math.sin
import kotlin.math.sqrt

/** Revolved pieces of a counterweighted pickup: dark ferrule, brushed nickel tube,
 * gold bushing, and faceted headshell. Geometry lives in the same entry frame as
 * the original arm bearing; front/back are solved again on every camera move. */
internal class PickupBridge {
    private val profiles = listOf(
        Segment(.70f,-.46f,.204f,.895f,-.795f,.218f,.046f,.054f,0),
        Segment(.856f,-.728f,.215f,.922f,-.845f,.223f,.073f,.07f,1),
        Segment(.901f,-.807f,.22f,.932f,-.864f,.225f,.069f,.060f,2),
        Segment(.765f,-.584f,.206f,.403f,.142f,.185f,.022f,.018f,0),
        Segment(.446f,.058f,.187f,.417f,.116f,.185f,.027f,.027f,2),
        Segment(.403f,.142f,.185f,.277f,.236f,.123f,.019f,.015f,0),
        Segment(.277f,.236f,.123f,.182f,.308f,.075f,.036f,.03f,1),
        Segment(.188f,.303f,.079f,.164f,.323f,.062f,.026f,.006f,2),
    )
    private data class Segment(val x:Float,val y:Float,val z:Float,val bx:Float,val by:Float,
        val bz:Float,val a:Float,val b:Float,val metal:Int)
    private val segments = profiles.size
    private val sides = 10
    val count = segments*sides*2
    private val worldA = FloatArray(count*3)
    private val worldB = FloatArray(count*3)
    private val zIndex = FloatArray(segments*sides)
    private val sort = IntArray(segments*sides) { it }
    private val cs = FloatArray(sides) { cos(it*6.2831855f/sides) }
    private val sn = FloatArray(sides) { sin(it*6.2831855f/sides) }
    // Lazily allocated: projecting the mount on a JVM requires no Android graphics.
    private val path by lazy { Path() }

    init {
        build(worldA,false)
        build(worldB,true)
    }

    private fun build(dst: FloatArray, playing: Boolean) {
        for ((i,s) in profiles.withIndex()) {
            fun shift(x:Float,y:Float,z:Float): FloatArray {
                val t = if(i<5 || playing) 0f else ((y-.142f)/.181f).coerceIn(0f,1f)
                return floatArrayOf(x+.132f*t,y,z+.178f*t)
            }
            val a=shift(s.x,s.y,s.z); val b=shift(s.bx,s.by,s.bz)
            val dx=b[0]-a[0]; val dy=b[1]-a[1]; val dz=b[2]-a[2]
            val xy=sqrt(dx*dx+dy*dy).coerceAtLeast(.001f)
            val len=sqrt(xy*xy+dz*dz)
            val ex=-dy/xy; val ey=dx/xy
            val fx=-dz*ey/len; val fy=dz*ex/len; val fz=xy/len
            for(end in 0..1) for(j in 0 until sides) {
                val k=3*((i*2+end)*sides+j)
                val p=if(end==0) a else b
                val r=if(end==0) s.a else s.b
                dst[k]=p[0]+r*(ex*cs[j]+fx*sn[j])
                dst[k+1]=p[1]+r*(ey*cs[j]+fy*sn[j])
                dst[k+2]=p[2]+r*fz*sn[j]
            }
        }
    }

    fun project(playing:Boolean, emit:(Int,Float,Float,Float)->Unit) {
        val p=if(playing) worldB else worldA
        for(i in 0 until count) emit(i,p[i*3],p[i*3+1],p[i*3+2])
    }

    private fun indices(face:Int, side:Int):Int {
        val base=face/sides*2*sides
        val j=face%sides
        return base+when(side) {
            0 -> j
            1 -> (j+1)%sides
            2 -> sides+(j+1)%sides
            else -> sides+j
        }
    }
    fun draw(scope:DrawScope, p:Array<Offset>, d:FloatArray, start:Int, front:Boolean, alpha:Float,
             focal:Float, economy:Boolean) = with(scope) {
        if (!front) {
            for(i in sort.indices) {
                zIndex[i]=(d[start+indices(i,0)]+d[start+indices(i,2)])*.5f
                sort[i]=i
            }
            // Groups normally share an order with a handful of crossings; intentional
            // bounded sorting (80 faces), never proportional to the number of memories.
            for(i in 1 until sort.size) {
                val f=sort[i]; var k=i
                while(k>0 && zIndex[sort[k-1]]>zIndex[f]) { sort[k]=sort[k-1]; k-- }
                sort[k]=f
            }
        }
        for(face in sort) {
            if((zIndex[face]>=0f)!=front || zIndex[face]>=2.60f) continue
            val i=start+indices(face,0); val j=start+indices(face,1)
            val k=start+indices(face,2); val l=start+indices(face,3)
            val a=p[i]; val b=p[j]; val c=p[k]; val e=p[l]
            val ab=b-a; val ac=c-a
            // Back-facing polygons can't contribute to the polished jacket.
            if(ab.x*ac.y-ab.y*ac.x<=0f) continue
            val ax=(a.x-center.x)*(2.75f-d[i])/focal
            val ay=(a.y-center.y)*(2.75f-d[i])/focal
            val bx=(b.x-center.x)*(2.75f-d[j])/focal-ax
            val by=(b.y-center.y)*(2.75f-d[j])/focal-ay
            val bz=d[j]-d[i]
            val cx=(c.x-center.x)*(2.75f-d[k])/focal-ax
            val cy=(c.y-center.y)*(2.75f-d[k])/focal-ay
            val cz=d[k]-d[i]
            val nx=by*cz-bz*cy; val ny=bz*cx-bx*cz; val nz=bx*cy-by*cx
            val norm=sqrt(nx*nx+ny*ny+nz*nz).coerceAtLeast(.000001f)
            val light=abs((-.45f*nx-.67f*ny+.59f*nz)/norm).coerceIn(0f,1f)
            val spec=light*light*light
            val tone=profiles[face/sides].metal
            val ink=when(tone) {
                1 -> Color(.10f+.36f*spec,.14f+.39f*spec,.21f+.43f*spec)
                2 -> Color(.42f+.55f*light,.30f+.55f*light,.15f+.51f*spec)
                else -> Color(.23f+.74f*light,.29f+.68f*light,.38f+.60f*light)
            }
            val s=path
            s.reset(); s.moveTo(a.x,a.y); s.lineTo(b.x,b.y); s.lineTo(c.x,c.y); s.lineTo(e.x,e.y); s.close()
            drawPath(s,ink,alpha=alpha)
            if(!economy && spec>.77f) drawLine(Color.White,a,e,.66f*density,alpha=alpha*spec*.74f)
        }
    }
}
