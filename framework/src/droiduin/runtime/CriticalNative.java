package droiduin.runtime;

import java.lang.annotation.ElementType;
import java.lang.annotation.Retention;
import java.lang.annotation.RetentionPolicy;
import java.lang.annotation.Target;

/**
 * Added by the translator to every method the app marks
 * {@code @dalvik.annotation.optimization.CriticalNative} (which has class retention): ART calls
 * such a native without {@code JNIEnv*} and {@code jclass}, and so does Droiduin, through an
 * adapter that {@code RegisterNatives} puts in front of its function
 * ({@code crates/droiduin/src/ndk/jni_env.rs}, which asks {@link NativeLoader#isCriticalNative}).
 */
@Retention(RetentionPolicy.RUNTIME)
@Target(ElementType.METHOD)
public @interface CriticalNative {}
