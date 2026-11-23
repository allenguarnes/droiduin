/*
 * Copyright (C) 2006 The Android Open Source Project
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
 */
// Derived from AOSP frameworks/base/graphics/java/android/graphics/ComposeShader.java @ android-15.0.0_r36
package android.graphics;

import droiduin.graphics.DisplayList;
import droiduin.graphics.Op;

/**
 * A subclass of shader that returns the composition of two other shaders, combined by a blend
 * mode: shader A's colors are the "dst" and shader B's the "src". Replayed as Skia's blend
 * shader ({@code SkShaders::Blend}).
 */
public class ComposeShader extends Shader {
    private final Shader mShaderA;
    private final Shader mShaderB;
    private final BlendMode mBlendMode;
    private Matrix mTmpMatrix;

    @Deprecated
    public ComposeShader(Shader shaderA, Shader shaderB, Xfermode mode) {
        this(shaderA, shaderB, mode != null && mode.blend != null ? mode.blend : BlendMode.SRC_OVER);
    }

    public ComposeShader(Shader shaderA, Shader shaderB, PorterDuff.Mode mode) {
        this(shaderA, shaderB, mode.blend);
    }

    public ComposeShader(Shader shaderA, Shader shaderB, BlendMode blendMode) {
        if (shaderA == null || shaderB == null) {
            throw new IllegalArgumentException("Shader parameters must not be null");
        }
        mShaderA = shaderA;
        mShaderB = shaderB;
        mBlendMode = blendMode;
    }

    @Override
    int version() {
        return (mVersion * 31 + mShaderA.version()) * 31 + mShaderB.version();
    }

    /** kind, blendMode, hasMatrix [, matrix[9]], shader A, shader B. */
    @Override
    void write(DisplayList dl) {
        if (mTmpMatrix == null) {
            mTmpMatrix = new Matrix();
        }
        boolean hasMatrix = getLocalMatrix(mTmpMatrix);
        dl.ensure(4 * 12);
        dl.i(Op.SHADER_COMPOSE);
        dl.i(mBlendMode.ordinal());
        dl.i(hasMatrix ? 1 : 0);
        if (hasMatrix) {
            dl.floats(mTmpMatrix.mValues, 0, 9);
        }
        mShaderA.write(dl);
        mShaderB.write(dl);
    }
}
