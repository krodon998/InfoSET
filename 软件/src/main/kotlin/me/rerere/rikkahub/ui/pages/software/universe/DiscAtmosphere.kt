package me.rerere.rikkahub.ui.pages.software.universe

import androidx.compose.ui.geometry.Offset
import android.graphics.Paint
import android.graphics.RuntimeShader
import android.os.Build
import androidx.annotation.RequiresApi
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.drawIntoCanvas
import androidx.compose.ui.graphics.nativeCanvas
import kotlin.math.cos
import kotlin.math.sin

/** Camera-space coordinates of the orthonormal local frame used by both the
 * particle cloud and the ray/plane intersection. Reuse the four arrays on drag. */
internal class DiscFrame {
    val u = FloatArray(3)
    val n = FloatArray(3)
    val v = FloatArray(3)
    val origin = FloatArray(3)

    fun update(plane: GalaxyPlane, yaw: Float, pitch: Float, tx: Float, ty: Float, tz: Float) {
        val cy = cos(yaw)
        val sy = sin(yaw)
        val cp = cos(pitch)
        val sp = sin(pitch)
        fun transform(a: FloatArray, x: Float, y: Float, z: Float) {
            val depth = z * cy - x * sy
            a[0] = x * cy + z * sy
            a[1] = y * cp - depth * sp
            a[2] = y * sp + depth * cp
        }
        transform(u, plane.x(1f, 0f, 0f), 0f, plane.z(1f, 0f, 0f))
        transform(n, plane.x(0f, 1f, 0f), plane.y(1f, 0f), plane.z(0f, 1f, 0f))
        transform(v, plane.x(0f, 0f, 1f), plane.y(0f, 1f), plane.z(0f, 0f, 1f))
        transform(origin, -tx, -ty, -tz)
    }
}

internal fun interface DiscAtmosphere {
    fun draw(scope: DrawScope, camera: UniverseCamera, radius: Float, seconds: Float, opticalShift: Offset)
}

internal fun discAtmosphere(plane: GalaxyPlane, color: Color, night: Boolean): DiscAtmosphere? =
    if (Build.VERSION.SDK_INT < 33) null else try {
        DiscShader(plane, color, night)
    } catch (_: IllegalArgumentException) {
        // Devices without this shader retain the native projected cloud and light pass.
        null
    }

@RequiresApi(33)
private class DiscShader(private val plane: GalaxyPlane, color: Color, night: Boolean) : DiscAtmosphere {
    private val frame = DiscFrame()
    private val gas = RuntimeShader(DISC).apply {
        setFloatUniform("tint", color.red, color.green, color.blue)
        setFloatUniform("night", if (night) 1f else 0f)
    }
    private val paint = Paint().apply { shader = gas }

    override fun draw(scope: DrawScope, camera: UniverseCamera, radius: Float, seconds: Float, opticalShift: Offset) {
        val scale = scope.size.minDimension * .43f * camera.zoom
        if (scale <= 0f || radius <= 0f) return
        frame.update(plane, camera.yaw, camera.pitch, camera.targetX, camera.targetY, camera.targetZ)
        gas.setFloatUniform("axisU", frame.u)
        gas.setFloatUniform("axisV", frame.v)
        gas.setFloatUniform("normal", frame.n)
        gas.setFloatUniform("origin", frame.origin)
        gas.setFloatUniform("lens", scope.center.x, scope.center.y, scale * 2.75f, radius)
        gas.setFloatUniform("clock", seconds)
        scope.drawIntoCanvas { canvas ->
            if (canvas.nativeCanvas.isHardwareAccelerated) {
                // Reassign after the uniforms change to invalidate Paint's native instance.
                paint.shader = gas
                // In optical coordinates, the real screen starts at -shift, not at zero.
                canvas.nativeCanvas.drawRect(-opticalShift.x, -opticalShift.y,
                    scope.size.width - opticalShift.x, scope.size.height - opticalShift.y, paint)
            }
        }
    }
}

// Match the logarithmic arms (10.053096 radians, pitch .22). Optical depth
// increases at grazing incidence. The lane on the observer's side obscures the
// underlying stellar population, while selectable stars are painted separately.
private const val DISC = """
    uniform float4 lens;
    uniform float3 axisU, axisV, normal, origin, tint;
    uniform float clock, night;

    float hash21(float2 p) {
        float3 a = fract(p.xyx * float3(.1031, .11369, .13787));
        a += dot(a, a.yzx + 19.19);
        return fract((a.x + a.y) * a.z);
    }
    float cloud(float2 p) {
        float2 i = floor(p);
        float2 f = fract(p);
        f = f * f * (3.0 - 2.0 * f);
        return mix(mix(hash21(i), hash21(i+float2(1,0)), f.x),
                   mix(hash21(i+float2(0,1)), hash21(i+float2(1,1)), f.x), f.y);
    }
    half4 main(float2 px) {
        float3 eye = float3(0, 0, 2.75) - origin;
        float3 ray = float3((px - lens.xy) / lens.z, -1.0);
        float slope = dot(ray, normal);
        if (abs(slope) < .002) return half4(0);
        float d = -dot(eye, normal) / slope;
        if (d < .15) return half4(0);
        float3 hit = (eye + d * ray) / lens.w;
        // Integrate the near and far luminous strata along the camera ray.
        // At a grazing angle the two dust lanes separate instead of flattening together.
        float2 p = float2(dot(hit, axisU), dot(hit, axisV));
        float2 shear = float2(dot(ray, axisU), dot(ray, axisV)) / slope;
        float volume = 0.0;
        for (int layer = -2; layer <= 2; ++layer) {
            float h = float(layer) * .034;
            float2 q = p + shear * h;
            float radius = max(length(q), .012);
            float phase = atan(q.y, q.x + .00001) - log(radius) / .22 - 10.053096;
            float density = (.32 + .68 * cloud(q * 37.0 + h * 80.0 + .01 * clock))
                * smoothstep(.0, .98, cos(2.0 * phase));
            volume += density * exp(-abs(h) * 16.0) * (1.0 - smoothstep(.63, 1.05, radius));
        }
        float r2 = dot(p, p);
        if (r2 > 1.32) return half4(0);
        float r = sqrt(max(.00001, r2));
        float nearSide = smoothstep(-.25, .32, hit.z);
        float opacity = smoothstep(.002, .10, abs(slope)) * (1.0 - smoothstep(.74, 1.14, r));
        float coarse = cloud(p * 14.0 + .009 * clock);
        float grain = cloud(p * 58.0 + 3.8 * coarse);
        float lace = .56 * coarse + .29 * grain + .15 * cloud(p * 147.0);
        float theta = atan(p.y, p.x + .00001) - log(max(.08,r)) / .22 - 10.053096;
        float crest = cos(theta * 2.0 + (coarse - .5) * 1.3);
        float arms = smoothstep(.12, 1.0, crest) * smoothstep(.08, .21, r);
        float absorption = smoothstep(.73,1.0,cos(2.0 * theta - .77 + (grain - .5) * .85))
            * smoothstep(.09,.21,r) * (.16 + .84 * nearSide) * lace;
        float centerLight = exp(-r * 10.0);
        float reflection = (.11 + .89 * arms) * lace * lace;
        float3 gas = mix(tint, float3(.85,.89,1), grain * .53);
        float3 hot = mix(gas, float3(1,.91,.77), smoothstep(.05,.72,centerLight));
        float3 ink = mix(float3(.16,.25,.48), hot, night);
        float3 shade = mix(float3(.91,.95,1), float3(.009,.016,.048), night);
        float alpha = opacity * clamp(.69 * centerLight + reflection * .68 + absorption * .88 + .132 * volume, 0.0, .84);
        float3 rgb = mix(ink, shade, smoothstep(.02,.44,absorption));
        return half4(rgb * alpha, alpha);
    }
"""
