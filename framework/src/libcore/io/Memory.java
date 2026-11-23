package libcore.io;

/**
 * Android's {@code libcore.io.Memory}, present but empty. Protobuf's {@code UnsafeUtil} probes
 * for this class to detect Android, and R8 turns that probe into a direct class reference, so a
 * missing class crashes apps that shade protobuf (Firebase). Without the {@code peek}/{@code
 * poke} methods it looks for, protobuf uses its portable code path.
 */
public final class Memory {
    private Memory() {}
}
