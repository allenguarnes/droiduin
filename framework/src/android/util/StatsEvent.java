package android.util;

/**
 * A statsd atom ({@code @SystemApi}, so outside the public API apps compile against, but on
 * every device since API 30, where app-packaged libraries such as Cronet use it). Values are
 * kept as a type tag and the value, little-endian; Droiduin has no statsd to send them to
 * ({@link StatsLog#write} drops them).
 */
@droiduin.Internal
public final class StatsEvent {
    private static final byte TYPE_INT = 0x00;
    private static final byte TYPE_LONG = 0x01;
    private static final byte TYPE_STRING = 0x02;
    private static final byte TYPE_LIST = 0x03;
    private static final byte TYPE_FLOAT = 0x04;
    private static final byte TYPE_BOOLEAN = 0x05;
    private static final byte TYPE_BYTE_ARRAY = 0x06;
    private static final byte TYPE_ANNOTATION = 0x0f;

    private final int mAtomId;
    private final byte[] mBytes;
    private final int mNumBytes;

    private StatsEvent(int atomId, byte[] bytes, int numBytes) {
        mAtomId = atomId;
        mBytes = bytes;
        mNumBytes = numBytes;
    }

    public static Builder newBuilder() {
        return new Builder();
    }

    public int getAtomId() {
        return mAtomId;
    }

    public byte[] getBytes() {
        return mBytes;
    }

    public int getNumBytes() {
        return mNumBytes;
    }

    public void release() {
    }

    public static final class Builder {
        private int mAtomId;
        private byte[] mBuf = new byte[64];
        private int mPos;

        private Builder() {
        }

        public Builder setAtomId(int atomId) {
            mAtomId = atomId;
            return this;
        }

        public Builder writeBoolean(boolean value) {
            put(TYPE_BOOLEAN);
            put((byte) (value ? 1 : 0));
            return this;
        }

        public Builder writeInt(int value) {
            put(TYPE_INT);
            putInt(value);
            return this;
        }

        public Builder writeLong(long value) {
            put(TYPE_LONG);
            putInt((int) value);
            putInt((int) (value >>> 32));
            return this;
        }

        public Builder writeFloat(float value) {
            put(TYPE_FLOAT);
            putInt(Float.floatToIntBits(value));
            return this;
        }

        public Builder writeString(String value) {
            byte[] utf8 = value == null ? new byte[0]
                    : value.getBytes(java.nio.charset.StandardCharsets.UTF_8);
            put(TYPE_STRING);
            putBytes(utf8);
            return this;
        }

        public Builder writeByteArray(byte[] value) {
            put(TYPE_BYTE_ARRAY);
            putBytes(value == null ? new byte[0] : value);
            return this;
        }

        public Builder writeBooleanArray(boolean[] values) {
            list(TYPE_BOOLEAN, values.length);
            for (boolean v : values) {
                put((byte) (v ? 1 : 0));
            }
            return this;
        }

        public Builder writeIntArray(int[] values) {
            list(TYPE_INT, values.length);
            for (int v : values) {
                putInt(v);
            }
            return this;
        }

        public Builder writeLongArray(long[] values) {
            list(TYPE_LONG, values.length);
            for (long v : values) {
                putInt((int) v);
                putInt((int) (v >>> 32));
            }
            return this;
        }

        public Builder writeFloatArray(float[] values) {
            list(TYPE_FLOAT, values.length);
            for (float v : values) {
                putInt(Float.floatToIntBits(v));
            }
            return this;
        }

        public Builder writeStringArray(String[] values) {
            list(TYPE_STRING, values.length);
            for (String v : values) {
                putBytes(v == null ? new byte[0]
                        : v.getBytes(java.nio.charset.StandardCharsets.UTF_8));
            }
            return this;
        }

        public Builder writeAttributionChain(int[] uids, String[] tags) {
            for (int i = 0; i < uids.length; i++) {
                writeInt(uids[i]);
                writeString(i < tags.length ? tags[i] : null);
            }
            return this;
        }

        public Builder addBooleanAnnotation(byte annotationId, boolean value) {
            put(TYPE_ANNOTATION);
            put(annotationId);
            put((byte) (value ? 1 : 0));
            return this;
        }

        public Builder addIntAnnotation(byte annotationId, int value) {
            put(TYPE_ANNOTATION);
            put(annotationId);
            putInt(value);
            return this;
        }

        public Builder usePooledBuffer() {
            return this;
        }

        public StatsEvent build() {
            return new StatsEvent(mAtomId, java.util.Arrays.copyOf(mBuf, mPos), mPos);
        }

        private void list(byte elementType, int count) {
            put(TYPE_LIST);
            put(elementType);
            putInt(count);
        }

        private void put(byte b) {
            if (mPos == mBuf.length) {
                mBuf = java.util.Arrays.copyOf(mBuf, mBuf.length * 2);
            }
            mBuf[mPos++] = b;
        }

        private void putInt(int v) {
            put((byte) v);
            put((byte) (v >>> 8));
            put((byte) (v >>> 16));
            put((byte) (v >>> 24));
        }

        private void putBytes(byte[] b) {
            putInt(b.length);
            for (byte x : b) {
                put(x);
            }
        }
    }
}
