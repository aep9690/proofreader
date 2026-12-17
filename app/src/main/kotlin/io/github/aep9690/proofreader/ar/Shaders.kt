package io.github.aep9690.proofreader.ar

import android.opengl.GLES30

/** GLSL for the camera-plus-depth view, and helpers to compile it. */
internal object Shaders {
    const val VERTEX = """#version 300 es
layout(location = 0) in vec4 a_Position;
layout(location = 1) in vec2 a_TexCoord;
out vec2 v_TexCoord;
void main() {
    gl_Position = a_Position;
    v_TexCoord = a_TexCoord;
}
"""

    /**
     * Camera image, with raw depth tinted over it: near = orange, far = blue, no depth = no tint.
     * Tint strength follows confidence, so unreliable depth fades out.
     */
    const val FRAGMENT = """#version 300 es
#extension GL_OES_EGL_image_external_essl3 : require
precision mediump float;
uniform samplerExternalOES u_Camera;
uniform sampler2D u_Depth;
uniform sampler2D u_Confidence;
uniform float u_ShowDepth;
in vec2 v_TexCoord;
out vec4 o_Color;

const float MAX_MM = 1500.0;

vec3 ramp(float t) {
    // orange (#ff5a1f) -> white -> blue
    vec3 near = vec3(1.0, 0.353, 0.122);
    vec3 mid = vec3(1.0, 1.0, 1.0);
    vec3 far = vec3(0.2, 0.45, 1.0);
    return t < 0.5 ? mix(near, mid, t * 2.0) : mix(mid, far, t * 2.0 - 1.0);
}

void main() {
    vec4 camera = texture(u_Camera, v_TexCoord);
    if (u_ShowDepth > 0.5) {
        vec2 bytes = texture(u_Depth, v_TexCoord).rg;     // low, high byte / 255
        float mm = bytes.r * 255.0 + bytes.g * 255.0 * 256.0;
        float confidence = texture(u_Confidence, v_TexCoord).r;
        if (mm > 0.0) {
            float t = clamp(mm / MAX_MM, 0.0, 1.0);
            camera.rgb = mix(camera.rgb, ramp(t), 0.65 * confidence);
        }
    }
    o_Color = camera;
}
"""

    fun program(
        vertexSource: String,
        fragmentSource: String,
    ): Int {
        val vs = compile(GLES30.GL_VERTEX_SHADER, vertexSource)
        val fs = compile(GLES30.GL_FRAGMENT_SHADER, fragmentSource)
        val program = GLES30.glCreateProgram()
        GLES30.glAttachShader(program, vs)
        GLES30.glAttachShader(program, fs)
        GLES30.glLinkProgram(program)
        val ok = IntArray(1)
        GLES30.glGetProgramiv(program, GLES30.GL_LINK_STATUS, ok, 0)
        check(ok[0] != 0) { "shader link failed: ${GLES30.glGetProgramInfoLog(program)}" }
        GLES30.glDeleteShader(vs)
        GLES30.glDeleteShader(fs)
        return program
    }

    private fun compile(
        type: Int,
        source: String,
    ): Int {
        val shader = GLES30.glCreateShader(type)
        GLES30.glShaderSource(shader, source)
        GLES30.glCompileShader(shader)
        val ok = IntArray(1)
        GLES30.glGetShaderiv(shader, GLES30.GL_COMPILE_STATUS, ok, 0)
        check(ok[0] != 0) { "shader compile failed: ${GLES30.glGetShaderInfoLog(shader)}" }
        return shader
    }
}
