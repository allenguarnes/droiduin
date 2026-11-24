/*
 * Copyright (C) 2008-2012 The Android Open Source Project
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
// Derived from AOSP frameworks/base/rs/java/android/renderscript/RenderScript.java @ android-15.0.0_r36

package android.renderscript;

import android.content.Context;
import android.graphics.Bitmap;
import android.util.Log;
import android.view.Surface;

import java.nio.ByteBuffer;
import java.nio.ByteOrder;
import java.util.ArrayList;
import java.util.concurrent.atomic.AtomicLong;
import java.util.concurrent.locks.ReentrantReadWriteLock;

/**
 * A RenderScript context on a CPU driver of our own. The public API and context bookkeeping
 * are AOSP's; the {@code n*} methods AOSP routes through {@code librs_jni} are implemented
 * here in Java: objects get ids from a counter, an {@link Allocation} keeps its cells in a
 * direct buffer ({@link Allocation#mData}), and intrinsic kernels run in {@link Intrinsics}
 * (Rust natives). There is no driver for compiled kernels: creating a {@link ScriptC} fails
 * with {@link RSRuntimeException}, as on a device without the RenderScript driver.
 *
 * <p>An allocation created over a bitmap with {@link Allocation#USAGE_SHARED} shares its
 * cells with the bitmap on Android. The bitmap's pixels live in Skia here, so such an
 * allocation reads the bitmap before each access and writes it back after each write.
 */
@Deprecated
public class RenderScript {
    static final String LOG_TAG = "RenderScript_jni";

    private static ArrayList<RenderScript> mProcessContextList = new ArrayList<RenderScript>();
    private boolean mIsProcessContext = false;
    private int mContextFlags = 0;
    private int mContextSdkVersion = 0;

    private Context mApplicationContext;

    public static final int CREATE_FLAG_NONE = 0x0000;
    public static final int CREATE_FLAG_LOW_LATENCY = 0x0002;
    public static final int CREATE_FLAG_LOW_POWER = 0x0004;
    static final int CREATE_FLAG_WAIT_FOR_ATTACH = 0x0008;

    /** Object handles are 64-bit, as on a 64-bit device (FieldPacker pads them to 32 bytes). */
    static int sPointerSize = 8;

    static final long sMinorVersion = 1;

    /** Ids for contexts and objects; 0 means none. */
    private static final AtomicLong sIds = new AtomicLong();

    static long newId() {
        return sIds.incrementAndGet();
    }

    public static long getMinorVersion() {
        return sMinorVersion;
    }

    public enum ContextType {
        NORMAL (0),
        DEBUG (1),
        PROFILE (2);

        int mID;
        ContextType(int id) {
            mID = id;
        }
    }

    ContextType mContextType;
    ReentrantReadWriteLock mRWLock;
    long mContext;
    private boolean mDestroyed = false;

    volatile Element mElement_U8;
    volatile Element mElement_I8;
    volatile Element mElement_U16;
    volatile Element mElement_I16;
    volatile Element mElement_U32;
    volatile Element mElement_I32;
    volatile Element mElement_U64;
    volatile Element mElement_I64;
    volatile Element mElement_F16;
    volatile Element mElement_F32;
    volatile Element mElement_F64;
    volatile Element mElement_BOOLEAN;

    volatile Element mElement_ELEMENT;
    volatile Element mElement_TYPE;
    volatile Element mElement_ALLOCATION;
    volatile Element mElement_SAMPLER;
    volatile Element mElement_SCRIPT;
    volatile Element mElement_MESH;
    volatile Element mElement_PROGRAM_FRAGMENT;
    volatile Element mElement_PROGRAM_VERTEX;
    volatile Element mElement_PROGRAM_RASTER;
    volatile Element mElement_PROGRAM_STORE;
    volatile Element mElement_FONT;

    volatile Element mElement_A_8;
    volatile Element mElement_RGB_565;
    volatile Element mElement_RGB_888;
    volatile Element mElement_RGBA_5551;
    volatile Element mElement_RGBA_4444;
    volatile Element mElement_RGBA_8888;

    volatile Element mElement_HALF_2;
    volatile Element mElement_HALF_3;
    volatile Element mElement_HALF_4;

    volatile Element mElement_FLOAT_2;
    volatile Element mElement_FLOAT_3;
    volatile Element mElement_FLOAT_4;

    volatile Element mElement_DOUBLE_2;
    volatile Element mElement_DOUBLE_3;
    volatile Element mElement_DOUBLE_4;

    volatile Element mElement_UCHAR_2;
    volatile Element mElement_UCHAR_3;
    volatile Element mElement_UCHAR_4;

    volatile Element mElement_CHAR_2;
    volatile Element mElement_CHAR_3;
    volatile Element mElement_CHAR_4;

    volatile Element mElement_USHORT_2;
    volatile Element mElement_USHORT_3;
    volatile Element mElement_USHORT_4;

    volatile Element mElement_SHORT_2;
    volatile Element mElement_SHORT_3;
    volatile Element mElement_SHORT_4;

    volatile Element mElement_UINT_2;
    volatile Element mElement_UINT_3;
    volatile Element mElement_UINT_4;

    volatile Element mElement_INT_2;
    volatile Element mElement_INT_3;
    volatile Element mElement_INT_4;

    volatile Element mElement_ULONG_2;
    volatile Element mElement_ULONG_3;
    volatile Element mElement_ULONG_4;

    volatile Element mElement_LONG_2;
    volatile Element mElement_LONG_3;
    volatile Element mElement_LONG_4;

    volatile Element mElement_YUV;

    volatile Element mElement_MATRIX_4X4;
    volatile Element mElement_MATRIX_3X3;
    volatile Element mElement_MATRIX_2X2;

    volatile Sampler mSampler_CLAMP_NEAREST;
    volatile Sampler mSampler_CLAMP_LINEAR;
    volatile Sampler mSampler_CLAMP_LINEAR_MIP_LINEAR;
    volatile Sampler mSampler_WRAP_NEAREST;
    volatile Sampler mSampler_WRAP_LINEAR;
    volatile Sampler mSampler_WRAP_LINEAR_MIP_LINEAR;
    volatile Sampler mSampler_MIRRORED_REPEAT_NEAREST;
    volatile Sampler mSampler_MIRRORED_REPEAT_LINEAR;
    volatile Sampler mSampler_MIRRORED_REPEAT_LINEAR_MIP_LINEAR;

    public static class RSMessageHandler implements Runnable {
        protected int[] mData;
        protected int mID;
        protected int mLength;
        public void run() {
        }
    }

    RSMessageHandler mMessageCallback = null;

    public void setMessageHandler(RSMessageHandler msg) {
        mMessageCallback = msg;
    }

    public RSMessageHandler getMessageHandler() {
        return mMessageCallback;
    }

    /** Messages go to the context's scripts; intrinsics read none. */
    public void sendMessage(int id, int[] data) {
        validate();
    }

    public static class RSErrorHandler implements Runnable {
        protected String mErrorMessage;
        protected int mErrorNum;
        public void run() {
        }
    }

    RSErrorHandler mErrorCallback = null;

    public void setErrorHandler(RSErrorHandler msg) {
        mErrorCallback = msg;
    }

    public RSErrorHandler getErrorHandler() {
        return mErrorCallback;
    }

    public enum Priority {
        LOW (15),
        NORMAL (-8);

        int mID;
        Priority(int id) {
            mID = id;
        }
    }

    void validateObject(BaseObj o) {
        if (o != null) {
            if (o.mRS != this) {
                throw new RSIllegalArgumentException("Attempting to use an object across contexts.");
            }
        }
    }

    void validate() {
        if (mContext == 0) {
            throw new RSInvalidStateException("Calling RS with no Context active.");
        }
    }

    /** Kernels run on every core whatever the priority. */
    public void setPriority(Priority p) {
        validate();
    }

    RenderScript(Context ctx) {
        mContextType = ContextType.NORMAL;
        if (ctx != null) {
            mApplicationContext = ctx.getApplicationContext();
        }
        mRWLock = new ReentrantReadWriteLock();
    }

    public final Context getApplicationContext() {
        return mApplicationContext;
    }

    /** Compiled kernels are never cached: there is no driver to compile them. */
    static String getCachePath() {
        return null;
    }

    private static RenderScript internalCreate(Context ctx, int sdkVersion, ContextType ct, int flags) {
        if ((flags & ~(CREATE_FLAG_LOW_LATENCY | CREATE_FLAG_LOW_POWER |
                       CREATE_FLAG_WAIT_FOR_ATTACH)) != 0) {
            throw new RSIllegalArgumentException("Invalid flags passed.");
        }

        RenderScript rs = new RenderScript(ctx);
        rs.mContext = newId();
        rs.mContextType = ct;
        rs.mContextFlags = flags;
        rs.mContextSdkVersion = sdkVersion;
        return rs;
    }

    public static RenderScript create(Context ctx) {
        return create(ctx, ContextType.NORMAL);
    }

    public static RenderScript create(Context ctx, ContextType ct) {
        return create(ctx, ct, CREATE_FLAG_NONE);
    }

    public static RenderScript create(Context ctx, ContextType ct, int flags) {
        int v = ctx.getApplicationInfo().targetSdkVersion;
        return create(ctx, v, ct, flags);
    }

    private static RenderScript create(Context ctx, int sdkVersion, ContextType ct, int flags) {
        if (sdkVersion < 23) {
            return internalCreate(ctx, sdkVersion, ct, flags);
        }

        synchronized (mProcessContextList) {
            for (RenderScript prs : mProcessContextList) {
                if ((prs.mContextType == ct) &&
                    (prs.mContextFlags == flags) &&
                    (prs.mContextSdkVersion == sdkVersion)) {

                    return prs;
                }
            }

            RenderScript prs = internalCreate(ctx, sdkVersion, ct, flags);
            prs.mIsProcessContext = true;
            mProcessContextList.add(prs);
            return prs;
        }
    }

    public static void releaseAllContexts() {
        ArrayList<RenderScript> oldList;
        synchronized (mProcessContextList) {
            oldList = mProcessContextList;
            mProcessContextList = new ArrayList<RenderScript>();
        }

        for (RenderScript prs : oldList) {
            prs.mIsProcessContext = false;
            prs.destroy();
        }
        oldList.clear();
    }

    public static RenderScript createMultiContext(Context ctx, ContextType ct, int flags, int API_number) {
        return internalCreate(ctx, API_number, ct, flags);
    }

    public void contextDump() {
        validate();
    }

    /** Kernels and copies complete before their calls return. */
    public void finish() {
    }

    public void destroy() {
        if (mIsProcessContext) {
            // users cannot destroy a process context
            return;
        }
        validate();
        synchronized (this) {
            if (mDestroyed) {
                return;
            }
            mDestroyed = true;
        }
        ReentrantReadWriteLock.WriteLock wlock = mRWLock.writeLock();
        wlock.lock();
        mContext = 0;
        wlock.unlock();
    }

    boolean isAlive() {
        return mContext != 0;
    }

    // ---- Objects ----

    void nAssignName(long obj, byte[] name) {
        validate();
    }

    /** Names live in {@link BaseObj#getName}; the driver keeps none of its own. */
    String nGetName(long obj) {
        validate();
        return null;
    }

    /** Buffers belong to their Java objects and go with them. */
    void nObjDestroy(long id) {
    }

    long nElementCreate(long type, int kind, boolean norm, int vecSize) {
        validate();
        return newId();
    }

    long nElementCreate2(long[] elements, String[] names, int[] arraySizes) {
        validate();
        return newId();
    }

    long nTypeCreate(long eid, int x, int y, int z, boolean mips, boolean faces, int yuv) {
        validate();
        return newId();
    }

    long nSamplerCreate(int magFilter, int minFilter, int wrapS, int wrapT, int wrapR, float aniso) {
        validate();
        return newId();
    }

    // ---- Allocations ----

    long nAllocationCreateTyped(long type, int mip, int usage, long pointer) {
        validate();
        return newId();
    }

    long nAllocationCreateFromBitmap(long type, int mip, Bitmap bmp, int usage) {
        validate();
        return newId();
    }

    long nAllocationCreateBitmapBackedAllocation(long type, int mip, Bitmap bmp, int usage) {
        validate();
        return newId();
    }

    long nAllocationCubeCreateFromBitmap(long type, int mip, Bitmap bmp, int usage) {
        validate();
        return newId();
    }

    /** Bitmaps with a shared allocation are synced by {@link Allocation#syncAll} itself. */
    void nAllocationSyncAll(Allocation a, int src) {
        a.getID(this);
    }

    void nAllocationGenerateMipmaps(Allocation a) {
        a.getID(this);
        pull(a);
        Type t = a.mType;
        int es = t.mElement.getBytesSize();
        if (t.mElement.mType.mSize != 1 || t.mElement.mElements != null) {
            throw new RSIllegalArgumentException("Mipmaps need 8-bit pixel elements.");
        }
        int faces = t.mDimFaces ? 6 : 1;
        for (int f = 0; f < faces; f++) {
            int w = t.mDimX, h = Math.max(t.mDimY, 1);
            for (int lod = 1; lod < lodCount(t); lod++) {
                int nw = Math.max(w >> 1, 1), nh = Math.max(h >> 1, 1);
                int src = cellOffset(a, 0, 0, 0, lod - 1, f), dst = cellOffset(a, 0, 0, 0, lod, f);
                for (int y = 0; y < nh; y++) {
                    int y0 = Math.min(2 * y, h - 1), y1 = Math.min(2 * y + 1, h - 1);
                    for (int x = 0; x < nw; x++) {
                        int x0 = Math.min(2 * x, w - 1), x1 = Math.min(2 * x + 1, w - 1);
                        for (int c = 0; c < es; c++) {
                            int s = (a.mData.get(src + (y0 * w + x0) * es + c) & 0xff)
                                    + (a.mData.get(src + (y0 * w + x1) * es + c) & 0xff)
                                    + (a.mData.get(src + (y1 * w + x0) * es + c) & 0xff)
                                    + (a.mData.get(src + (y1 * w + x1) * es + c) & 0xff);
                            a.mData.put(dst + (y * nw + x) * es + c, (byte) ((s + 2) >> 2));
                        }
                    }
                }
                w = nw;
                h = nh;
            }
        }
        push(a);
    }

    void nAllocationCopyFromBitmap(Allocation a, Bitmap b) {
        a.getID(this);
        b.readPixelsDirect(a.mData.duplicate());
        if (b != a.mBitmap) {
            push(a);
        }
    }

    void nAllocationCopyToBitmap(Allocation a, Bitmap b) {
        a.getID(this);
        pull(a);
        b.writePixelsDirect(a.mData.duplicate());
    }

    void nAllocationData1D(Allocation a, int off, int mip, int count, Object d, int sizeBytes,
            Element.DataType dt, int mSize, boolean usePadding) {
        a.getID(this);
        pull(a);
        copyIn(a.mData, cellOffset(a, off, 0, 0, mip, 0), d, 0, sizeBytes, mSize, usePadding);
        push(a);
    }

    void nAllocationElementData(Allocation a, int xoff, int yoff, int zoff, int mip, int compIdx,
            byte[] d, int sizeBytes) {
        a.getID(this);
        pull(a);
        int at = cellOffset(a, xoff, yoff, zoff, mip, 0) + a.mType.mElement.mOffsetInBytes[compIdx];
        a.mData.put(at, d, 0, sizeBytes);
        push(a);
    }

    void nAllocationData2D(Allocation dst, int dstXoff, int dstYoff, int dstMip, int dstFace,
            int width, int height, Allocation src, int srcXoff, int srcYoff, int srcMip,
            int srcFace) {
        dst.getID(this);
        src.getID(this);
        pull(dst);
        pull(src);
        int rowBytes = width * dst.mType.mElement.getBytesSize();
        for (int y = 0; y < height; y++) {
            int s = cellOffset(src, srcXoff, srcYoff + y, 0, srcMip, srcFace);
            dst.mData.put(cellOffset(dst, dstXoff, dstYoff + y, 0, dstMip, dstFace), src.mData,
                    s, rowBytes);
        }
        push(dst);
    }

    void nAllocationData2D(Allocation a, int xoff, int yoff, int mip, int face, int w, int h,
            Object d, int sizeBytes, Element.DataType dt, int mSize, boolean usePadding) {
        a.getID(this);
        pull(a);
        int rowBytes = sizeBytes / h;
        for (int y = 0; y < h; y++) {
            copyIn(a.mData, cellOffset(a, xoff, yoff + y, 0, mip, face), d,
                    y * packed(rowBytes, usePadding), rowBytes, mSize, usePadding);
        }
        push(a);
    }

    void nAllocationData2D(Allocation a, int xoff, int yoff, int mip, int face, Bitmap b) {
        a.getID(this);
        int es = a.mType.mElement.getBytesSize();
        ByteBuffer pixels = ByteBuffer.allocateDirect(b.getWidth() * b.getHeight() * es)
                .order(ByteOrder.nativeOrder());
        b.readPixelsDirect(pixels);
        nAllocationData2D(a, xoff, yoff, mip, face, b.getWidth(), b.getHeight(), pixels,
                pixels.capacity(), Element.DataType.UNSIGNED_8, 1, false);
    }

    void nAllocationData3D(Allocation dst, int dstXoff, int dstYoff, int dstZoff, int dstMip,
            int width, int height, int depth, Allocation src, int srcXoff, int srcYoff,
            int srcZoff, int srcMip) {
        dst.getID(this);
        src.getID(this);
        pull(dst);
        pull(src);
        int rowBytes = width * dst.mType.mElement.getBytesSize();
        for (int z = 0; z < depth; z++) {
            for (int y = 0; y < height; y++) {
                int s = cellOffset(src, srcXoff, srcYoff + y, srcZoff + z, srcMip, 0);
                dst.mData.put(cellOffset(dst, dstXoff, dstYoff + y, dstZoff + z, dstMip, 0),
                        src.mData, s, rowBytes);
            }
        }
        push(dst);
    }

    void nAllocationData3D(Allocation a, int xoff, int yoff, int zoff, int mip, int w, int h,
            int depth, Object d, int sizeBytes, Element.DataType dt, int mSize,
            boolean usePadding) {
        a.getID(this);
        pull(a);
        int rowBytes = sizeBytes / (h * depth);
        for (int z = 0; z < depth; z++) {
            for (int y = 0; y < h; y++) {
                copyIn(a.mData, cellOffset(a, xoff, yoff + y, zoff + z, mip, 0), d,
                        (z * h + y) * packed(rowBytes, usePadding), rowBytes, mSize, usePadding);
            }
        }
        push(a);
    }

    void nAllocationRead(Allocation a, Object d, Element.DataType dt, int mSize,
            boolean usePadding) {
        a.getID(this);
        pull(a);
        int bytes = a.mType.getCount() * a.mType.mElement.getBytesSize();
        copyOut(a.mData, 0, d, 0, bytes, mSize, usePadding);
    }

    void nAllocationRead1D(Allocation a, int off, int mip, int count, Object d, int sizeBytes,
            Element.DataType dt, int mSize, boolean usePadding) {
        a.getID(this);
        pull(a);
        copyOut(a.mData, cellOffset(a, off, 0, 0, mip, 0), d, 0, sizeBytes, mSize, usePadding);
    }

    void nAllocationElementRead(Allocation a, int xoff, int yoff, int zoff, int mip,
            int compIdx, byte[] d, int sizeBytes) {
        a.getID(this);
        pull(a);
        int at = cellOffset(a, xoff, yoff, zoff, mip, 0) + a.mType.mElement.mOffsetInBytes[compIdx];
        a.mData.get(at, d, 0, sizeBytes);
    }

    void nAllocationRead2D(Allocation a, int xoff, int yoff, int mip, int face, int w, int h,
            Object d, int sizeBytes, Element.DataType dt, int mSize, boolean usePadding) {
        a.getID(this);
        pull(a);
        int rowBytes = sizeBytes / h;
        for (int y = 0; y < h; y++) {
            copyOut(a.mData, cellOffset(a, xoff, yoff + y, 0, mip, face), d,
                    y * packed(rowBytes, usePadding), rowBytes, mSize, usePadding);
        }
    }

    void nAllocationRead3D(Allocation a, int xoff, int yoff, int zoff, int mip, int w, int h,
            int depth, Object d, int sizeBytes, Element.DataType dt, int mSize,
            boolean usePadding) {
        a.getID(this);
        pull(a);
        int rowBytes = sizeBytes / (h * depth);
        for (int z = 0; z < depth; z++) {
            for (int y = 0; y < h; y++) {
                copyOut(a.mData, cellOffset(a, xoff, yoff + y, zoff + z, mip, 0), d,
                        (z * h + y) * packed(rowBytes, usePadding), rowBytes, mSize, usePadding);
            }
        }
    }

    /** No driver-side type objects: {@link Allocation#getType} already knows its type. */
    long nAllocationGetType(Allocation a) {
        return 0;
    }

    void nAllocationResize1D(Allocation a, int dimX) {
        a.getID(this);
        ByteBuffer old = a.mData;
        a.mData = Allocation.newData(dimX * a.mType.mElement.getBytesSize());
        a.mData.put(0, old, 0, Math.min(old.capacity(), a.mData.capacity()));
    }

    ByteBuffer nAllocationGetByteBuffer(Allocation a, long[] stride, int xBytesSize, int dimY,
            int dimZ) {
        a.getID(this);
        stride[0] = xBytesSize;
        return a.mData.duplicate().order(ByteOrder.nativeOrder());
    }

    /** No camera or producer can feed an allocation: IO_INPUT has no surface. */
    void nAllocationSetupBufferQueue(Allocation a, int numAlloc) {
        throw new RSRuntimeException("USAGE_IO_INPUT allocations are not supported");
    }

    void nAllocationShareBufferQueue(Allocation a, Allocation b) {
        throw new RSRuntimeException("USAGE_IO_INPUT allocations are not supported");
    }

    Surface nAllocationGetSurface(Allocation a) {
        throw new RSRuntimeException("USAGE_IO_INPUT allocations are not supported");
    }

    /** A null surface detaches; a real one would need IO_OUTPUT presentation. */
    void nAllocationSetSurface(Allocation a, Surface sur) {
        if (sur != null) {
            throw new RSRuntimeException("USAGE_IO_OUTPUT allocations are not supported");
        }
    }

    void nAllocationIoSend(Allocation a) {
        throw new RSRuntimeException("USAGE_IO_OUTPUT allocations are not supported");
    }

    long nAllocationIoReceive(Allocation a) {
        throw new RSRuntimeException("USAGE_IO_INPUT allocations are not supported");
    }

    // ---- Scripts ----

    long nScriptCCreate(String resName, String cacheDir, byte[] script, int length) {
        validate();
        return 0;
    }

    long nScriptIntrinsicCreate(int id, long eid) {
        validate();
        return newId();
    }

    long nScriptKernelIDCreate(Script s, int slot, int sig) {
        s.getID(this);
        return newId();
    }

    long nScriptInvokeIDCreate(Script s, int slot) {
        s.getID(this);
        return newId();
    }

    long nScriptFieldIDCreate(Script s, int slot) {
        s.getID(this);
        return newId();
    }

    void nScriptForEach(Script s, int slot, Allocation[] ins, Allocation out, byte[] params,
            int[] limits) {
        s.getID(this);
        if (ins != null) {
            for (Allocation in : ins) {
                in.getID(this);
                pull(in);
            }
        }
        if (out != null) {
            out.getID(this);
            pull(out);
        }
        Intrinsics.forEach(s, slot, ins, out, limits);
        if (out != null) {
            push(out);
        }
    }

    // ---- Cell layout and copies ----

    static int lodCount(Type t) {
        if (!t.mDimMipmaps) {
            return 1;
        }
        int n = 1, x = t.mDimX, y = t.mDimY, z = t.mDimZ;
        while (x > 1 || y > 1 || z > 1) {
            x = Math.max(x >> 1, 1);
            y = Math.max(y >> 1, 1);
            z = Math.max(z >> 1, 1);
            n++;
        }
        return n;
    }

    /**
     * The byte offset of cell (x, y, z) of level {@code lod} of cube face {@code face}: faces
     * one after another, each holding its levels from the largest down, cells row-major.
     */
    static int cellOffset(Allocation a, int x, int y, int z, int lod, int face) {
        Type t = a.mType;
        int es = t.mElement.getBytesSize();
        int dx = t.mDimX, dy = Math.max(t.mDimY, 1), dz = Math.max(t.mDimZ, 1);
        int cells = 0;
        for (int l = 0; l < lodCount(t); l++) {
            cells += Math.max(dx >> l, 1) * Math.max(dy >> l, 1) * Math.max(dz >> l, 1);
        }
        int at = face * cells;
        for (int l = 0; l < lod; l++) {
            at += Math.max(dx >> l, 1) * Math.max(dy >> l, 1) * Math.max(dz >> l, 1);
        }
        int lx = Math.max(dx >> lod, 1), ly = Math.max(dy >> lod, 1);
        return (at + (z * ly + y) * lx + x) * es;
    }

    /**
     * Copies {@code src} (a primitive array, or a buffer for bitmap pixels) from byte
     * {@code from} into {@code bytes} bytes of {@code dst} at {@code at}. With {@code pad} the
     * source holds packed 3-component cells of {@code compSize}-byte components, and each
     * lands in a 4-component cell: the source then has 3/4 of {@code bytes}.
     */
    static void copyIn(ByteBuffer dst, int at, Object src, int from, int bytes, int compSize,
            boolean pad) {
        if (!pad) {
            put(dst, at, src, from, bytes);
            return;
        }
        int cell = 3 * compSize;
        for (int i = 0; i < bytes; i += 4 * compSize) {
            put(dst, at + i, src, from, cell);
            from += cell;
        }
    }

    /** The source bytes of {@code bytes} allocation bytes: 3/4 of them with padding. */
    private static int packed(int bytes, boolean pad) {
        return pad ? bytes / 4 * 3 : bytes;
    }

    /** The reverse of {@link #copyIn}: dropping the padding component with {@code pad}. */
    static void copyOut(ByteBuffer src, int at, Object dst, int from, int bytes, int compSize,
            boolean pad) {
        if (!pad) {
            get(src, at, dst, from, bytes);
            return;
        }
        int cell = 3 * compSize;
        for (int i = 0; i < bytes; i += 4 * compSize) {
            get(src, at + i, dst, from, cell);
            from += cell;
        }
    }

    private static void put(ByteBuffer dst, int at, Object src, int from, int bytes) {
        ByteBuffer d = dst.duplicate().order(ByteOrder.nativeOrder());
        d.position(at);
        if (src instanceof byte[] a) {
            d.put(a, from, bytes);
        } else if (src instanceof short[] a) {
            d.asShortBuffer().put(a, from >> 1, bytes >> 1);
        } else if (src instanceof int[] a) {
            d.asIntBuffer().put(a, from >> 2, bytes >> 2);
        } else if (src instanceof float[] a) {
            d.asFloatBuffer().put(a, from >> 2, bytes >> 2);
        } else if (src instanceof long[] a) {
            d.asLongBuffer().put(a, from >> 3, bytes >> 3);
        } else if (src instanceof double[] a) {
            d.asDoubleBuffer().put(a, from >> 3, bytes >> 3);
        } else if (src instanceof boolean[] a) {
            for (int i = 0; i < bytes; i++) {
                d.put(a[from + i] ? (byte) 1 : 0);
            }
        } else if (src instanceof char[] a) {
            d.asCharBuffer().put(a, from >> 1, bytes >> 1);
        } else {
            d.put(at, (ByteBuffer) src, from, bytes);
        }
    }

    private static void get(ByteBuffer src, int at, Object dst, int from, int bytes) {
        ByteBuffer s = src.duplicate().order(ByteOrder.nativeOrder());
        s.position(at);
        if (dst instanceof byte[] a) {
            s.get(a, from, bytes);
        } else if (dst instanceof short[] a) {
            s.asShortBuffer().get(a, from >> 1, bytes >> 1);
        } else if (dst instanceof int[] a) {
            s.asIntBuffer().get(a, from >> 2, bytes >> 2);
        } else if (dst instanceof float[] a) {
            s.asFloatBuffer().get(a, from >> 2, bytes >> 2);
        } else if (dst instanceof long[] a) {
            s.asLongBuffer().get(a, from >> 3, bytes >> 3);
        } else if (dst instanceof double[] a) {
            s.asDoubleBuffer().get(a, from >> 3, bytes >> 3);
        } else if (dst instanceof boolean[] a) {
            for (int i = 0; i < bytes; i++) {
                a[from + i] = s.get() != 0;
            }
        } else if (dst instanceof char[] a) {
            s.asCharBuffer().get(a, from >> 1, bytes >> 1);
        } else {
            throw new RSIllegalArgumentException("Object passed is not an array of primitives.");
        }
    }

    /** Whether {@code a} stands for its bitmap's memory (see the class comment). */
    private static boolean shared(Allocation a) {
        return a.mBitmap != null && (a.mUsage & Allocation.USAGE_SHARED) != 0
                && !a.mBitmap.isRecycled();
    }

    /** Refreshes a shared allocation from its bitmap before it is read or partly written. */
    static void pull(Allocation a) {
        if (shared(a)) {
            a.mBitmap.readPixelsDirect(a.mData.duplicate());
        }
    }

    /** Writes a shared allocation back to its bitmap after it was written. */
    static void push(Allocation a) {
        if (shared(a)) {
            a.mBitmap.writePixelsDirect(a.mData.duplicate());
        }
    }
}
