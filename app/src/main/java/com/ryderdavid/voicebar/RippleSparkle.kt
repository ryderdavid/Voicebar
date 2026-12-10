/*
 * The shader text and its uniforms are from the Android Open Source Project's
 * frameworks/base/graphics/java/android/graphics/drawable/RippleShader.java:
 *
 * Copyright (C) 2021 The Android Open Source Project
 *
 * Licensed under the Apache License, Version 2.0 (the "License");
 * you may not use this file except in compliance with the License.
 * You may obtain a copy of the License at
 *
 *      http://www.apache.org/licenses/LICENSE-2.0
 *
 * Unless required by applicable law or agreed to in writing, software
 * distributed under the License is distributed on an "AS IS" BASIS,
 * WITHOUT WARRANTIES OR CONDITIONS OF ANY KIND, either express or implied.
 * See the License for the specific language governing permissions and
 * limitations under the License.
 *
 * Changed for Voicebar: Kotlin, the mask input removed (the caller clips), and the
 * timing of RippleAnimationSession folded into [progress].
 */
package com.ryderdavid.voicebar

import android.graphics.RuntimeShader
import android.os.Build
import android.view.animation.PathInterpolator
import androidx.annotation.RequiresApi
import kotlin.math.cos
import kotlin.math.sin

/**
 * voicebar-h1rk: the system ripple of Android 12 and later (the grainy, shimmering wash you see in
 * Google's apps on a Pixel), as a shader a custom-drawn view can use. Android 13+ only.
 */
@RequiresApi(Build.VERSION_CODES.TIRAMISU)
class RippleSparkle {
    val shader = RuntimeShader(SHADER)

    /**
     * Sets the shader for a ripple that began [age] ms ago at ([touchX], [touchY]) on a control
     * centered at ([cx], [cy]), [w] by [h]; [sinceRelease] is ms since the finger lifted, or -1
     * while it's down. Returns false once the ripple has finished.
     */
    fun set(touchX: Float, touchY: Float, cx: Float, cy: Float, w: Float, h: Float, radius: Float, color: Int, sparkle: Int, age: Float, sinceRelease: Float, startPhase: Float): Boolean {
        val p = progress(age, sinceRelease)
        if (p >= 1f) return false
        shader.setFloatUniform("in_origin", cx, cy)
        shader.setFloatUniform("in_touch", touchX, touchY)
        shader.setFloatUniform("in_progress", p)
        shader.setFloatUniform("in_maxRadius", radius * 2.3f)
        val densityScale = 2.1f
        shader.setFloatUniform("in_resolutionScale", 1f / w, 1f / h)
        shader.setFloatUniform("in_noiseScale", densityScale / w, densityScale / h)
        shader.setColorUniform("in_color", color)
        shader.setColorUniform("in_sparkleColor", sparkle)
        noisePhase(startPhase + MAX_NOISE_PHASE * (age / NOISE_MS).coerceAtMost(1f))
        return true
    }

    private fun noisePhase(phase: Float) {
        shader.setFloatUniform("in_noisePhase", phase * 0.001f)
        shader.setFloatUniform("in_turbulencePhase", phase)
        val scale = 1.5
        shader.setFloatUniform("in_tCircle1", (scale * 0.5 + phase * 0.01 * cos(scale * 0.55)).toFloat(), (scale * 0.5 + phase * 0.01 * sin(scale * 0.55)).toFloat())
        shader.setFloatUniform("in_tCircle2", (scale * 0.2 + phase * -0.0066 * cos(scale * 0.45)).toFloat(), (scale * 0.2 + phase * -0.0066 * sin(scale * 0.45)).toFloat())
        shader.setFloatUniform("in_tCircle3", (scale + phase * -0.0066 * cos(scale * 0.35)).toFloat(), (scale + phase * -0.0066 * sin(scale * 0.35)).toFloat())
        val r1 = phase * PI_ROTATE_RIGHT + 1.7 * Math.PI
        shader.setFloatUniform("in_tRotation1", cos(r1).toFloat(), sin(r1).toFloat())
        val r2 = phase * PI_ROTATE_LEFT + 2 * Math.PI
        shader.setFloatUniform("in_tRotation2", cos(r2).toFloat(), sin(r2).toFloat())
        val r3 = phase * PI_ROTATE_RIGHT + 2.75 * Math.PI
        shader.setFloatUniform("in_tRotation3", cos(r3).toFloat(), sin(r3).toFloat())
    }

    companion object {
        const val ENTER_MS = 450f
        const val EXIT_MS = 375f
        const val NOISE_MS = 7000f
        const val MAX_NOISE_PHASE = NOISE_MS / 214f
        /** The sparkles' color in the system ripple: white, a little over half there. */
        const val SPARKLE = 0x8dffffff.toInt()
        private val FAST_OUT_SLOW_IN = PathInterpolator(0.4f, 0f, 0.2f, 1f)
        private const val PI_ROTATE_RIGHT = Math.PI * 0.0078125
        private const val PI_ROTATE_LEFT = Math.PI * -0.0078125

        /**
         * The system's timing: it grows to half over [ENTER_MS] and holds there while the finger's
         * down; once it's let go (and has finished growing) it runs out the other half over [EXIT_MS].
         */
        fun progress(age: Float, sinceRelease: Float): Float {
            val enter = 0.5f * FAST_OUT_SLOW_IN.getInterpolation((age / ENTER_MS).coerceIn(0f, 1f))
            if (sinceRelease < 0f) return enter
            val exiting = sinceRelease - (ENTER_MS - (age - sinceRelease)).coerceAtLeast(0f)
            return if (exiting <= 0f) enter else 0.5f + 0.5f * (exiting / EXIT_MS).coerceAtMost(1f)
        }

        private const val SHADER = """
uniform vec2 in_origin;
uniform vec2 in_touch;
uniform float in_progress;
uniform float in_maxRadius;
uniform vec2 in_resolutionScale;
uniform vec2 in_noiseScale;
uniform float in_noisePhase;
uniform float in_turbulencePhase;
uniform vec2 in_tCircle1;
uniform vec2 in_tCircle2;
uniform vec2 in_tCircle3;
uniform vec2 in_tRotation1;
uniform vec2 in_tRotation2;
uniform vec2 in_tRotation3;
layout(color) uniform vec4 in_color;
layout(color) uniform vec4 in_sparkleColor;
float triangleNoise(vec2 n) {
  n  = fract(n * vec2(5.3987, 5.4421));
  n += dot(n.yx, n.xy + vec2(21.5351, 14.3137));
  float xy = n.x * n.y;
  return fract(xy * 95.4307) + fract(xy * 75.04961) - 1.0;
}
const float PI = 3.1415926535897932384626;

float threshold(float v, float l, float h) {
    return step(l, v) * (1.0 - step(h, v));
}
float sparkles(vec2 uv, float t) {
  float n = triangleNoise(uv);
  float s = 0.0;
  for (float i = 0; i < 4; i += 1) {
    float l = i * 0.1;
    float h = l + 0.05;
    float o = sin(PI * (t + 0.35 * i));
    s += threshold(n + o, l, h);
  }
  return saturate(s) * in_sparkleColor.a;
}
float softCircle(vec2 uv, vec2 xy, float radius, float blur) {
  float blurHalf = blur * 0.5;
  float d = distance(uv, xy);
  return 1. - smoothstep(1. - blurHalf, 1. + blurHalf, d / radius);
}
float softRing(vec2 uv, vec2 xy, float radius, float progress, float blur) {
  float thickness = 0.05 * radius;
  float currentRadius = radius * progress;
  float circle_outer = softCircle(uv, xy, currentRadius + thickness, blur);
  float circle_inner = softCircle(uv, xy, max(currentRadius - thickness, 0.),     blur);
  return saturate(circle_outer - circle_inner);
}
float subProgress(float start, float end, float progress) {
    float sub = clamp(progress, start, end);
    return (sub - start) / (end - start);
}
mat2 rotate2d(vec2 rad){
  return mat2(rad.x, -rad.y, rad.y, rad.x);
}
float circle_grid(vec2 resolution, vec2 coord, float time, vec2 center,
    vec2 rotation, float cell_diameter) {
  coord = rotate2d(rotation) * (center - coord) + center;
  coord = mod(coord, cell_diameter) / resolution;
  float normal_radius = cell_diameter / resolution.y * 0.5;
  float radius = 0.65 * normal_radius;
  return softCircle(coord, vec2(normal_radius), radius, radius * 50.0);
}
float turbulence(vec2 uv, float t) {
  const vec2 scale = vec2(0.8);
  uv = uv * scale;
  float g1 = circle_grid(scale, uv, t, in_tCircle1, in_tRotation1, 0.17);
  float g2 = circle_grid(scale, uv, t, in_tCircle2, in_tRotation2, 0.2);
  float g3 = circle_grid(scale, uv, t, in_tCircle3, in_tRotation3, 0.275);
  float v = (g1 * g1 + g2 - g3) * 0.5;
  return saturate(0.45 + 0.8 * v);
}
vec4 main(vec2 p) {
    float fadeIn = subProgress(0., 0.13, in_progress);
    float scaleIn = subProgress(0., 1.0, in_progress);
    float fadeOutNoise = subProgress(0.4, 0.5, in_progress);
    float fadeOutRipple = subProgress(0.4, 1., in_progress);
    vec2 center = mix(in_touch, in_origin, saturate(in_progress * 2.0));
    float ring = softRing(p, center, in_maxRadius, scaleIn, 1.);
    float alpha = min(fadeIn, 1. - fadeOutNoise);
    vec2 uv = p * in_resolutionScale;
    vec2 densityUv = uv - mod(uv, in_noiseScale);
    float turb = turbulence(uv, in_turbulencePhase);
    float sparkleAlpha = sparkles(densityUv, in_noisePhase) * ring * alpha * turb;
    float fade = min(fadeIn, 1. - fadeOutRipple);
    float waveAlpha = softCircle(p, center, in_maxRadius * scaleIn, 1.) * fade * in_color.a;
    vec4 waveColor = vec4(in_color.rgb * waveAlpha, waveAlpha);
    vec4 sparkleColor = vec4(in_sparkleColor.rgb * in_sparkleColor.a, in_sparkleColor.a);
    return mix(waveColor, sparkleColor, sparkleAlpha);
}
"""
    }
}
