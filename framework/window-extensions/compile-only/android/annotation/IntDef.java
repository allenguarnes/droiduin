// Compile-time stand-in for the annotation the AOSP sources use (apps bring their own
// copy, or none: the class is not needed at run time). Not shipped.
package android.annotation;

public @interface IntDef {
    int[] value() default {};

    boolean flag() default false;
}
