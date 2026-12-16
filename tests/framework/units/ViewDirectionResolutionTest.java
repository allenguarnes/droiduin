import android.view.View;
import android.view.ViewParent;

/** View's layout/text direction and text alignment resolution queries (AOSP semantics). */
public class ViewDirectionResolutionTest {
    static void check(boolean cond, String what) {
        if (!cond) throw new AssertionError(what);
    }

    /** A ViewParent (like ViewRoot) whose canResolve* answers are {@code resolves}. */
    static ViewParent parent(boolean resolves) {
        return (ViewParent) java.lang.reflect.Proxy.newProxyInstance(
                ViewParent.class.getClassLoader(), new Class<?>[] { ViewParent.class },
                (proxy, method, a) -> method.getName().startsWith("canResolve") ? resolves
                        : method.getReturnType() == boolean.class ? Boolean.FALSE : null);
    }

    static void setParent(View v, ViewParent p) throws Exception {
        java.lang.reflect.Field f = View.class.getDeclaredField("mParent");
        f.setAccessible(true);
        f.set(v, p);
    }

    public static void main(String[] args) throws Exception {
        // Detached, all inherited: nothing can resolve (AOSP).
        View v = new View(null);
        check(!v.canResolveLayoutDirection(), "detached inherit layout direction");
        check(!v.canResolveTextDirection(), "detached inherit text direction");
        check(!v.canResolveTextAlignment(), "detached inherit text alignment");
        check(!v.isTextDirectionResolved() && !v.isTextAlignmentResolved(), "detached unresolved");
        check(v.getLayoutDirection() == View.LAYOUT_DIRECTION_LTR, "layout stays LTR");

        // Explicit values resolve without a parent.
        v.setLayoutDirection(View.LAYOUT_DIRECTION_LTR);
        v.setTextDirection(View.TEXT_DIRECTION_LOCALE);
        v.setTextAlignment(View.TEXT_ALIGNMENT_CENTER);
        check(v.canResolveLayoutDirection(), "explicit layout direction");
        check(v.canResolveTextDirection() && v.isTextDirectionResolved(), "explicit text direction");
        check(v.canResolveTextAlignment() && v.isTextAlignmentResolved(), "explicit text alignment");
        v.setLayoutDirection(View.LAYOUT_DIRECTION_INHERIT);
        check(!v.canResolveLayoutDirection(), "back to inherit");

        // Inherited values follow the parent's answer.
        View child = new View(null);
        setParent(child, parent(true));
        check(child.canResolveLayoutDirection() && child.canResolveTextDirection()
                && child.canResolveTextAlignment(), "parent resolves");
        check(child.isTextDirectionResolved() && child.isTextAlignmentResolved(), "resolved");
        setParent(child, parent(false));
        check(!child.canResolveLayoutDirection() && !child.canResolveTextDirection()
                && !child.canResolveTextAlignment(), "parent can't resolve");

        System.out.println("ok: ViewDirectionResolutionTest");
    }
}
