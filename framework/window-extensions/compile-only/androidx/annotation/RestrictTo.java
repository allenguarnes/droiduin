// Compile-time stand-in for the annotation the AOSP sources use (apps bring their own
// copy, or none: the class is not needed at run time). Not shipped.
package androidx.annotation;

public @interface RestrictTo {
    Scope[] value();

    enum Scope { LIBRARY, LIBRARY_GROUP, LIBRARY_GROUP_PREFIX, TESTS, SUBCLASSES }
}
