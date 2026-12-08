package com.lecturerecorder.app;

import android.content.Context;
import android.graphics.RectF;
import android.opengl.GLES20;

import androidx.media3.common.VideoFrameProcessingException;
import androidx.media3.common.util.GlProgram;
import androidx.media3.common.util.GlUtil;
import androidx.media3.common.util.Size;
import androidx.media3.effect.BaseGlShaderProgram;
import androidx.media3.effect.GlEffect;
import androidx.media3.effect.GlShaderProgram;

import java.util.List;

/**
 * Blur an area (v1.9): hides names, the chat or anything private before sharing. Up to 6 areas, as fractions of the
 * upright picture (left, top, right, bottom, 0..1), blurred heavily enough that text can't be read. Same idea as
 * the PC app's blur. Put it before Crop, so the areas are in the original picture.
 */
@androidx.annotation.OptIn(markerClass = androidx.media3.common.util.UnstableApi.class)   // Media3 effects marked "unstable" are used on purpose
final class BlurAreas implements GlEffect {
    static final int MAX = 6;
    private final float[][] rects;   // in texture coordinates: left, bottom, right, top (y up)

    BlurAreas(List<RectF> areas) {
        rects = new float[MAX][];
        for (int i = 0; i < MAX; i++) {
            RectF r = i < areas.size() ? areas.get(i) : null;
            rects[i] = r == null ? new float[]{-1, -1, -1, -1} : new float[]{r.left, 1 - r.bottom, r.right, 1 - r.top};
        }
    }

    @Override
    public GlShaderProgram toGlShaderProgram(Context context, boolean useHdr) throws VideoFrameProcessingException {
        return new Program(useHdr, rects);
    }

    private static final String VERTEX =
            "attribute vec4 aFramePosition;\n"
            + "varying vec2 vTexSamplingCoord;\n"
            + "void main() {\n"
            + "  gl_Position = aFramePosition;\n"
            + "  vTexSamplingCoord = vec2(aFramePosition.x * 0.5 + 0.5, aFramePosition.y * 0.5 + 0.5);\n"
            + "}\n";

    // 9 × 9 samples, spread out: a heavy blur inside the areas, the picture unchanged elsewhere
    private static final String FRAGMENT =
            "precision mediump float;\n"
            + "uniform sampler2D uTexSampler;\n"
            + "uniform vec4 uR0;\nuniform vec4 uR1;\nuniform vec4 uR2;\nuniform vec4 uR3;\nuniform vec4 uR4;\nuniform vec4 uR5;\n"
            + "uniform vec2 uStep;\n"
            + "varying vec2 vTexSamplingCoord;\n"
            + "bool inside(vec2 p, vec4 r) { return p.x >= r.x && p.x <= r.z && p.y >= r.y && p.y <= r.w; }\n"
            + "void main() {\n"
            + "  vec2 p = vTexSamplingCoord;\n"
            + "  if (!(inside(p, uR0) || inside(p, uR1) || inside(p, uR2) || inside(p, uR3) || inside(p, uR4) || inside(p, uR5))) {\n"
            + "    gl_FragColor = texture2D(uTexSampler, p);\n"
            + "    return;\n"
            + "  }\n"
            + "  vec4 sum = vec4(0.0);\n"
            + "  for (int dx = -4; dx <= 4; dx++) {\n"
            + "    for (int dy = -4; dy <= 4; dy++) {\n"
            + "      sum += texture2D(uTexSampler, p + vec2(float(dx), float(dy)) * uStep);\n"
            + "    }\n"
            + "  }\n"
            + "  gl_FragColor = sum / 81.0;\n"
            + "}\n";

    private static final class Program extends BaseGlShaderProgram {
        private final GlProgram gl;

        Program(boolean useHdr, float[][] rects) throws VideoFrameProcessingException {
            super(/* useHighPrecisionColorComponents= */ useHdr, /* texturePoolCapacity= */ 1);
            try {
                gl = new GlProgram(VERTEX, FRAGMENT);
            } catch (GlUtil.GlException e) {
                throw new VideoFrameProcessingException(e);
            }
            gl.setBufferAttribute("aFramePosition", GlUtil.getNormalizedCoordinateBounds(), GlUtil.HOMOGENEOUS_COORDINATE_VECTOR_SIZE);
            for (int i = 0; i < MAX; i++) gl.setFloatsUniform("uR" + i, rects[i]);
        }

        @Override
        public Size configure(int inputWidth, int inputHeight) {
            float px = Math.max(10f, Math.min(inputWidth, inputHeight) / 24f) / 4f;   // the blur reaches about 1/24 of the picture
            gl.setFloatsUniform("uStep", new float[]{px / Math.max(1, inputWidth), px / Math.max(1, inputHeight)});
            return new Size(inputWidth, inputHeight);
        }

        @Override
        public void drawFrame(int inputTexId, long presentationTimeUs) throws VideoFrameProcessingException {
            try {
                gl.use();
                gl.setSamplerTexIdUniform("uTexSampler", inputTexId, /* texUnitIndex= */ 0);
                gl.bindAttributesAndUniforms();
                GLES20.glDrawArrays(GLES20.GL_TRIANGLE_STRIP, /* first= */ 0, /* count= */ 4);
            } catch (GlUtil.GlException e) {
                throw new VideoFrameProcessingException(e, presentationTimeUs);
            }
        }

        @Override
        public void release() throws VideoFrameProcessingException {
            super.release();
            try { gl.delete(); } catch (GlUtil.GlException e) { throw new VideoFrameProcessingException(e); }
        }
    }
}
