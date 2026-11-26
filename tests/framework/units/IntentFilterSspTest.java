import android.content.IntentFilter;
import android.net.Uri;
import android.os.PatternMatcher;

/** Scheme-specific parts in intent filters, as AOSP matches them. */
public class IntentFilterSspTest {
    static void check(boolean ok, String what) {
        if (!ok) {
            throw new AssertionError(what);
        }
    }

    static int match(IntentFilter f, String uri) {
        Uri u = Uri.parse(uri);
        return f.match("android.intent.action.VIEW", null, u.getScheme(), u, null, "t");
    }

    public static void main(String[] args) {
        // Only a scheme-specific part: links whose part doesn't match are not taken.
        IntentFilter ssp = new IntentFilter("android.intent.action.VIEW");
        ssp.addDataScheme("http");
        ssp.addDataScheme("https");
        ssp.addDataSchemeSpecificPart("//example.net/?show=.*", PatternMatcher.PATTERN_SIMPLE_GLOB);
        check(ssp.countDataSchemeSpecificParts() == 1, "count");
        check(match(ssp, "http://") == IntentFilter.NO_MATCH_DATA, "bare http://");
        check(match(ssp, "https://example.org/a") == IntentFilter.NO_MATCH_DATA, "other link");
        check(match(ssp, "https://example.net/?show=1") > 0, "matching part");

        // A part or an authority: either matches.
        IntentFilter both = new IntentFilter("android.intent.action.VIEW");
        both.addDataScheme("package");
        both.addDataSchemeSpecificPart("com.example", PatternMatcher.PATTERN_LITERAL);
        both.addDataScheme("https");
        both.addDataAuthority("example.org", null);
        check((match(both, "package:com.example") & IntentFilter.MATCH_CATEGORY_MASK)
                == IntentFilter.MATCH_CATEGORY_SCHEME_SPECIFIC_PART, "package part");
        check(match(both, "package:com.other") == IntentFilter.NO_MATCH_DATA, "other package");
        check(match(both, "https://example.org/x") > 0, "authority");
        check(new IntentFilter(both).hasDataSchemeSpecificPart("com.example"), "copied");
        System.out.println("ok intent filter scheme-specific parts");
    }
}
