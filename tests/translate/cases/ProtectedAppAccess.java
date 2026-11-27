// An app subclass in another package uses its app superclass's protected members on a
// receiver typed as that superclass, as R8 leaves Google Keep's KeepProviderImpl.insert
// after inlining a lambda (`check-cast Lhyv;` then `invoke-virtual Lhyv;.m`). ART allows
// it; the JVM verifier wants a receiver of the current class (JVMS 4.10.1.8), so the
// translator routes these accesses through droiduin.runtime.MemberAccess. javac never
// emits it: p.Sub casts to p.Mark, which Retarget then renames to q.Base.
//@retarget p/Sub p/Mark q/Base all
//@runtime MemberAccess
import p.Sub;
import q.Base;
import q.Other;

public class ProtectedAppAccess {
    public static void main(String[] args) {
        Sub s = new Sub("s");
        Base o = new Other("o");
        System.out.println(s.peek(s));
        System.out.println(s.peek(o));
        System.out.println(s.peek(new Sub("t")));
        System.out.println(s.own());
    }
}
