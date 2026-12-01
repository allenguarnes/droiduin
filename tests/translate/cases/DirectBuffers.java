// ByteBuffer.allocateDirect and Buffer.isDirect: the translator sends app calls to
// droiduin.runtime.DirectBuffers, which on the runtime makes direct buffers array-backed as
// Android's are (tests/framework/ndk.sh checks that, with native code writing through
// GetDirectBufferAddress). Here the stand-in runs without the runtime's natives, so it falls
// back to the JDK's direct buffers, and both halves must agree: the calls keep their
// receivers (a null one still throws NullPointerException), results and exceptions, on every
// buffer class the call can name.
//@runtime DirectBuffers android/system/SystemCleaner
import java.nio.Buffer;
import java.nio.ByteBuffer;
import java.nio.ByteOrder;
import java.nio.CharBuffer;
import java.nio.FloatBuffer;
import java.nio.IntBuffer;

public class DirectBuffers {
    public static void main(String[] args) {
        ByteBuffer direct = ByteBuffer.allocateDirect(64);
        System.out.println("direct " + direct.isDirect() + " cap " + direct.capacity()
                + " pos " + direct.position() + " lim " + direct.limit()
                + " order " + direct.order() + " zero " + direct.get(63));
        direct.order(ByteOrder.LITTLE_ENDIAN).putInt(0, 0x01020304);
        System.out.println("bytes " + direct.get(0) + " " + direct.get(3));

        direct.position(8);
        ByteBuffer slice = direct.slice();
        FloatBuffer floats = direct.duplicate().order(ByteOrder.nativeOrder()).asFloatBuffer();
        Buffer plain = direct.asReadOnlyBuffer();
        System.out.println("derived " + slice.isDirect() + " " + floats.isDirect() + " "
                + plain.isDirect() + " " + direct.asIntBuffer().isDirect());

        ByteBuffer heap = ByteBuffer.wrap(new byte[8]);
        IntBuffer ints = IntBuffer.allocate(2);
        CharBuffer chars = CharBuffer.wrap("abc");
        System.out.println("heap " + heap.isDirect() + " " + ints.isDirect() + " "
                + chars.isDirect() + " " + heap.asFloatBuffer().isDirect());

        System.out.println("empty " + ByteBuffer.allocateDirect(0).capacity());
        try {
            ByteBuffer.allocateDirect(-1);
            System.out.println("negative allowed");
        } catch (IllegalArgumentException e) {
            System.out.println("negative " + e.getClass().getSimpleName());
        }
        ByteBuffer none = args.length > 99 ? heap : null;
        try {
            System.out.println("null " + none.isDirect());
        } catch (NullPointerException e) {
            System.out.println("null receiver throws");
        }
    }
}
