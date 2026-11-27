// A value whose paths disagree on its type (a Circle or a Square) passed where a class this
// class cannot access is expected (lib's package-private Shape): R8 output does this, e.g.
// Material's LinearProgressIndicator passing a drawable delegate in Google Drive. Dex code
// needs no cast there and ART checks nothing; the cast the JVM verifier needs must not fail
// with IllegalAccessError.
public class HiddenMergeType {
    static lib.Frame frame(boolean round) {
        return new lib.Frame(round ? new lib.Circle() : new lib.Square());
    }

    public static void main(String[] args) {
        System.out.println(frame(true).describe());
        System.out.println(frame(args.length > 0).describe());
    }
}
