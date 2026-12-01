//@noretention StrippedRetention$Key
import java.lang.annotation.Retention;
import java.lang.annotation.RetentionPolicy;

// An annotation type R8 stripped of its @Retention, used run-time visible: ART returns
// the use (the use site's visibility decides), so the translation must too.
public class StrippedRetention {
    @Retention(RetentionPolicy.RUNTIME)
    @interface Key {
        String value();
        boolean multi() default false;
    }

    @Key("store")
    interface Settings { }

    public static void main(String[] args) {
        Key k = Settings.class.getAnnotation(Key.class);
        System.out.println(k == null ? "missing" : k.value() + " " + k.multi());
    }
}
