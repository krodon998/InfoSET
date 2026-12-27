package me.rerere.rikkahub.ui.pages.software.universe

import android.graphics.Canvas
import android.graphics.Paint
import android.graphics.RuntimeShader
import android.os.Build
import androidx.annotation.RequiresApi
import kotlin.math.max
import kotlin.math.min

/** A photographic emulsion for the *galaxy itself*, not another star field. The optical
 * volume lives in the same orthonormal frame as its point population. Rays cross luminous
 * gas and absorbing material in actual camera order, including when observing from below.
 * Only large, populated catalogue objects get this pass; empty folders remain empty. */
internal interface SpectralEmulsion {
    fun expose(
        canvas: Canvas, cx: Float, cy: Float, focal: Float, x: Float, y: Float, scale: Float,
        extent: Float, u: Float, uy: Float, uz: Float, v: Float, vy: Float, vz: Float,
        n: Float, ny: Float, nz: Float, argb: Int, kind: Byte, seed: Float, light: Float,
    )
}

internal fun spectralEmulsion(night: Boolean): SpectralEmulsion? =
    if (Build.VERSION.SDK_INT < 33) null else try {
        EmulsionFilm(night)
    } catch (_: IllegalArgumentException) {
        null
    }

@RequiresApi(33)
private class EmulsionFilm(night: Boolean) : SpectralEmulsion {
    private val film = RuntimeShader(EMULSION).apply {
        setFloatUniform("night", if (night) 1f else 0f)
    }
    private val ink = Paint(Paint.ANTI_ALIAS_FLAG)

    override fun expose(
        canvas: Canvas, cx: Float, cy: Float, focal: Float, x: Float, y: Float, scale: Float,
        extent: Float, u: Float, uy: Float, uz: Float, v: Float, vy: Float, vz: Float,
        n: Float, ny: Float, nz: Float, argb: Int, kind: Byte, seed: Float, light: Float,
    ) {
        if (!canvas.isHardwareAccelerated || scale <= 0f || extent <= 0f || focal < 1f) return
        val ex = -(x - cx) / (extent * focal * scale)
        val ey = -(y - cy) / (extent * focal * scale)
        val ez = 2.75f / (scale * extent)
        film.setFloatUniform("eye", ex*u + ey*uy + ez*uz, ex*v + ey*vy + ez*vz, ex*n + ey*ny + ez*nz)
        film.setFloatUniform("row0", u, uy, uz)
        film.setFloatUniform("row1", v, vy, vz)
        film.setFloatUniform("row2", n, ny, nz)
        film.setFloatUniform("lens", cx, cy, focal * 2.75f)
        film.setFloatUniform("plate", kind.toFloat(), seed, light)
        film.setFloatUniform("dye", ((argb ushr 16) and 255) / 255f, ((argb ushr 8) and 255) / 255f, (argb and 255) / 255f)
        ink.shader = film
        // Off-axis bodies project asymmetrically. Bound the tangent cone of a sphere, not
        // the ellipse of a zero-thickness plane, so no luminous limb is flattened/clipped.
        val t = min(.96f, extent * scale * 1.18f / 2.75f)
        val w = (focal * 2.75f + kotlin.math.abs(x - cx)) * t / (1f - t) + 2f
        val h = (focal * 2.75f + kotlin.math.abs(y - cy)) * t / (1f - t) + 2f
        canvas.drawRect(max(0f,x-w), max(0f,y-h), min(cx*2f,x+w), min(cy*2f,y+h), ink)
    }
}

private const val EMULSION = """
uniform float3 eye, row0, row1, row2, lens, plate, dye;
uniform float night;
float grain(float2 p) {
    float3 a = fract(float3(p.xyx)*float3(.1097,.1031,.0973));
    a += dot(a,a.zxy + 21.17);
    return fract((a.x+a.y)*a.z);
}
float mist(float2 p) {
    float2 i=floor(p), f=fract(p);
    f=f*f*(3.0-2.0*f);
    return mix(mix(grain(i),grain(i+float2(1,0)),f.x),
               mix(grain(i+float2(0,1)),grain(i+1.0),f.x),f.y);
}
half4 main(float2 px) {
    float3 dir=float3((px-lens.xy)/lens.z,-1);
    float3 ray=normalize(float3(dot(dir,row0),dot(dir,row1),dot(dir,row2)));
    float along=-dot(eye,ray);
    // More precise than |eye|² - along² on distant objects.
    float3 middle=eye+ray*along;
    float d=1.24-dot(middle,middle);
    if (d<=0.0) return half4(0);
    float halfChord=sqrt(d);
    float nearT=max(0.0,along-halfChord), farT=along+halfChord;
    bool spheroid=plate.x==1.0 || plate.x==4.0;
    float thickness=spheroid?.47:.205;
    if(abs(ray.z)>.001) {
        float a=(-thickness-eye.z)/ray.z, b=(thickness-eye.z)/ray.z;
        nearT=max(nearT,min(a,b)); farT=min(farT,max(a,b));
    }
    if(farT<=nearT) return half4(0);
    float ds=(farT-nearT)*.125;
    float transmission=1.0;
    float3 acc=float3(0);
    float3 sheet=mix(float3(.25,.24,.34),mix(dye,float3(.80,.87,1),.24),night);
    float3 amber=mix(float3(.51,.31,.23),float3(1,.87,.64),night);
    float3 shadow=mix(float3(.33,.34,.40),float3(.019,.020,.044),night);
    for(int j=0;j<8;++j) {
        float3 p=eye+ray*(nearT+(float(j)+.5)*ds);
        float r=max(.009,length(p.xy));
        float phi=atan(p.y,p.x+.00001);
        float grain0=mist(p.xy*8.1+float2(plate.y*1.8,p.z*3.0));
        float grain1=mist(p.xy*24.0+2.13*grain0);
        float veins=.67*grain0+.33*grain1;
        float h=p.z-.066*r*sin(phi*2.0+plate.y);
        float lane=cos(2.0*phi-4.1*log(r)-plate.y+.92*(veins-.5));
        float arm=smoothstep(-.33,.91,lane);
        float fat=exp(-abs(h)*26.0);
        if(plate.x==3.0) arm=exp(-abs(r-.71-.049*cos(3.0*phi))*13.0);
        if(plate.x==2.0) arm=smoothstep(.19,.80,veins)*(.53+.47*cos(1.8*phi+r*2.6));
        float veil=(1.0-smoothstep(.66,1.09,r))*fat;
        float gas=veil*(.25+arm*2.5)*(.22+1.4*veins);
        float extinction=veil*smoothstep(.54,1.0,cos(2.0*phi-4.1*log(r)-plate.y+.71))*(.5+veins)*1.9;
        float core=exp(-length(float3(p.x,p.y,p.z*1.65))*8.6)*7.0;
        if(spheroid) {
            float ell=length(float3(p.x,p.y*1.24,p.z*1.87));
            gas=exp(-ell*4.9)*(.66+veins*1.7);
            extinction=gas*exp(-abs(h)*34.0)*(.5+.66*grain1);
        }
        float knots=smoothstep(.54,.82,veins)*arm;
        float3 lit=mix(sheet,amber,clamp(.19+.56*knots,0.0,.85));
        float opacity=gas+extinction+core;
        float a=1.0-exp(-ds*opacity*1.65);
        acc+=transmission*a*(gas*lit+extinction*shadow+core*amber)/max(.001,opacity);
        transmission*=1.0-a;
    }
    return half4(acc*plate.z,(1.0-transmission)*plate.z);
}
"""
