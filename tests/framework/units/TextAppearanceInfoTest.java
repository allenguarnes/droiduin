import android.os.LocaleList;
import android.view.inputmethod.CursorAnchorInfo;
import android.view.inputmethod.TextAppearanceInfo;

/** The text appearance an editor reports with its cursor (Chromium does for every field). */
public final class TextAppearanceInfoTest {
    public static void main(String[] args) {
        TextAppearanceInfo plain = new TextAppearanceInfo.Builder().build();
        assert plain.getTextSize() == -1 && plain.getSystemFontFamilyName() == null;
        assert plain.getTextLocales().equals(LocaleList.getAdjustedDefault());
        TextAppearanceInfo.Builder b = new TextAppearanceInfo.Builder()
                .setTextSize(16.5f).setTextColor(0xff112233).setAllCaps(true);
        TextAppearanceInfo info = b.build();
        assert info.getTextSize() == 16.5f && info.getTextColor() == 0xff112233 && info.isAllCaps();
        assert info.equals(b.build()) && !info.equals(plain);
        CursorAnchorInfo anchor = new CursorAnchorInfo.Builder().setTextAppearanceInfo(info).build();
        assert anchor.getTextAppearanceInfo() == info;
        System.out.println("ok: TextAppearanceInfo");
    }
}
