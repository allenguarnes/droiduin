// Compile-time stand-in for the annotation the AOSP sources use (apps bring their own
// copy, or none: the class is not needed at run time). Not shipped.
package androidx.annotation;

public @interface IntRange {
    long from() default Long.MIN_VALUE;

    long to() default Long.MAX_VALUE;
}
