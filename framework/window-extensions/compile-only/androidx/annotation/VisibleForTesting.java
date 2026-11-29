// Compile-time stand-in for the annotation the AOSP sources use (apps bring their own
// copy, or none: the class is not needed at run time). Not shipped.
package androidx.annotation;

public @interface VisibleForTesting {
    int otherwise() default 2;
}
