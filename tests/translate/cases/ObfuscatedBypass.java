// An R8-obfuscated copy of LSPosed's HiddenApiBypass (a fake beside this file: renamed
// class, reshaped invoke, a static sun.misc.Unsafe field, a static initializer naming
// "getUnsafe" and "artMethod"). The translator knows it by that shape: the initializer is
// dropped, the reshaped method throws NoSuchMethodException (callers already catch
// ReflectiveOperationException), and a method keeping the library API's name and
// parameters forwards to droiduin.runtime.HiddenApiBypass. The fake behaves the same on a
// plain JVM, so both halves print the same. A protobuf-like Unsafe holder (getUnsafe, but no
// ART names) is left alone: if it matched, ready() would throw and the exit code differ.
//@runtime HiddenApiBypass ClassLoaders
import obf.UnsafeHolder;
import obf.nk3;

public class ObfuscatedBypass {
    public static void main(String[] args) {
        System.out.println("trigger " + nk3.a);
        try {
            Object runtime = nk3.a(null, "getRuntime");
            nk3.a(runtime, "setHiddenApiExemptions", (Object) new String[] {"L"});
            System.out.println("no throw");
        } catch (ReflectiveOperationException e) {
            System.out.println("caught " + e.getClass().getName());
        }
        System.out.println("exempt " + nk3.setHiddenApiExemptions("L"));
        System.out.println("holder " + UnsafeHolder.ready());
    }
}
