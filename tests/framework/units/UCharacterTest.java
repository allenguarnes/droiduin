import android.icu.lang.UCharacter;
import android.icu.lang.UCharacterCategory;
import android.icu.lang.UProperty;

/**
 * UCharacter over the JDK's character data answers as ICU: general categories (Java's
 * numbering skips 17), binary properties of code points and of one-code-point strings
 * (Default_Ignorable_Code_Point, emoji), and false for properties that aren't of code points.
 */
public class UCharacterTest {
    static void check(boolean ok, String what) {
        if (!ok) {
            throw new AssertionError(what);
        }
    }

    public static void main(String[] args) {
        check(UCharacter.getType('A') == UCharacterCategory.UPPERCASE_LETTER, "Lu");
        check(UCharacter.getType(0xE000) == UCharacterCategory.PRIVATE_USE, "Co");
        check(UCharacter.getType(0xD800) == UCharacterCategory.SURROGATE, "Cs");
        check(UCharacter.getIntPropertyValue('5', UProperty.GENERAL_CATEGORY)
                == UCharacterCategory.DECIMAL_DIGIT_NUMBER, "gc Nd");
        int di = UProperty.DEFAULT_IGNORABLE_CODE_POINT;
        check(UCharacter.hasBinaryProperty(0x200B, di), "ZWSP ignorable");
        check(UCharacter.hasBinaryProperty(0xE0041, di), "tag ignorable");
        check(!UCharacter.hasBinaryProperty(0x0600, di), "prepended mark not ignorable");
        check(!UCharacter.hasBinaryProperty('a', di), "a not ignorable");
        check(UCharacter.hasBinaryProperty(0x1F600, UProperty.EMOJI), "emoji");
        check(UCharacter.hasBinaryProperty("😀", UProperty.EMOJI), "emoji string");
        check(!UCharacter.hasBinaryProperty("ab", UProperty.ALPHABETIC), "two code points");
        check(!UCharacter.hasBinaryProperty(0x1F600, UProperty.RGI_EMOJI), "string property");
        check(UCharacter.isLowerCase('a') && !UCharacter.isLowerCase(0xAA), "Ll only");
        check(UCharacter.isULowercase(0xAA), "Lowercase property");
        check(!UCharacter.isLegal(0xFFFF) && UCharacter.isLegal("a😀"), "legal");
        check(UCharacter.toString(0x110000) == null, "invalid code point");
        System.out.println("ok: UCharacterTest");
    }
}
