package com.elegantgeek.appreplacer

import android.graphics.Bitmap
import android.graphics.BitmapShader
import android.graphics.RuntimeShader
import android.graphics.Shader
import android.os.Build

/**
 * 一块真玻璃：拿背后那张模糊过的屏幕，按圆角矩形的 SDF 做边缘折射和轻微色散，
 * 再叠一层容器色。API 33 以下或着色器编不出来，就退回普通渐变。
 * 参考的是液态玻璃底栏常见的单 pass AGSL 管线（KernelSU / WeChat-LiquidGlass 那一套）。
 */
object LiquidGlass {

    private const val SRC = """
uniform shader backdrop;
uniform float2 size;
uniform float radius;
uniform float4 tint;
uniform float refraction;
uniform float dispersion;

float sdRoundRect(float2 p, float2 b, float r) {
    float2 q = abs(p - b) - (b - r);
    return length(max(q, 0.0)) + min(max(q.x, q.y), 0.0) - r;
}

half4 main(float2 fragCoord) {
    float2 c = size * 0.5;
    float d = sdRoundRect(fragCoord, c, radius);
    float2 dir = normalize(fragCoord - c + float2(0.0001));
    // Bend the backdrop toward the lens centre, never outside the crop.
    float edge = 1.0 - smoothstep(-refraction * 1.25, 0.0, d);

    float2 uv = fragCoord - dir * refraction * edge;
    float disp = dispersion * edge;
    half4 cr = backdrop.eval(uv + dir * disp);
    half4 cg = backdrop.eval(uv);
    half4 cb = backdrop.eval(uv - dir * disp);
    half3 bg = half3(cr.r, cg.g, cb.b);

    half3 col = mix(bg, tint.rgb, half(tint.a));

    float up = clamp(1.0 - fragCoord.y / size.y, 0.0, 1.0);
    float spec = pow(max(0.0, dot(dir, normalize(float2(-0.35, -1.0)))), 3.0) * 0.10 * (0.30 + 0.70 * up);
    col += half(spec);

    // A very small inner rim only; no milky full-card wash.
    col += half(smoothstep(-1.5, 0.0, d) * 0.025);

    float shade = smoothstep(size.y * 0.55, size.y, fragCoord.y) * 0.06;
    col *= half(1.0 - shade);

    return half4(col, 1.0);
}
"""

    fun build(
        backdrop: Bitmap,
        width: Float,
        height: Float,
        radiusPx: Float,
        tint: Int,
        refractionPx: Float,
        dispersionPx: Float
    ): Shader? {
        if (Build.VERSION.SDK_INT < 33 || width <= 0f || height <= 0f) return null
        return runCatching {
            val shader = RuntimeShader(SRC)
            val bitmapShader = BitmapShader(backdrop, Shader.TileMode.CLAMP, Shader.TileMode.CLAMP)
            val sx = width / backdrop.width.toFloat()
            val sy = height / backdrop.height.toFloat()
            val m = android.graphics.Matrix()
            m.setScale(sx, sy)
            bitmapShader.setLocalMatrix(m)
            shader.setInputShader("backdrop", bitmapShader)
            shader.setFloatUniform("size", width, height)
            shader.setFloatUniform("radius", radiusPx)
            shader.setColorUniform("tint", tint)
            shader.setFloatUniform("refraction", refractionPx)
            shader.setFloatUniform("dispersion", dispersionPx)
            shader
        }.getOrNull()
    }
}
