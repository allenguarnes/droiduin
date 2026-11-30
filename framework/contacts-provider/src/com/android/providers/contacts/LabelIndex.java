package com.android.providers.contacts;

import java.text.Normalizer;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;

/**
 * Droiduin's stand-in for the ICU {@code AlphabeticIndex.ImmutableIndex} that
 * {@link ContactLocaleUtils} builds its index buckets with (android.icu's AlphabeticIndex, which
 * needs ICU's collation and exemplar data, isn't implemented in Droiduin's framework).
 *
 * <p>It has ICU's bucket layout for the scripts of the label locales: an underflow bucket
 * "…" first (names that start with punctuation or symbols), then the labels of the primary
 * locale's script, then those of the other scripts in ICU's root order (Latin, Greek, Cyrillic,
 * Hebrew, Arabic, Thai, Hangul, Kana), and an overflow bucket "…" last (scripts without
 * labels: Han...). After a Hangul or Kana primary script comes an inflow bucket "…", as ICU
 * gives Korean and Japanese, which is where Japanese puts Kanji. A name goes into the bucket of
 * the last label of its first letter's script at or before that letter, accents and letter
 * case ignored (Latin, Greek and Cyrillic), final forms as their letters (Greek, Hebrew,
 * Arabic), Hangul syllables and jamo by their initial consonant, kana by their row.
 *
 * <p>Differences from ICU: Latin labels are A to Z in every locale (no locale letters such as
 * Spanish Ñ or Swedish Å, Ä, Ö), there are no Han stroke or pinyin labels, and no inflow
 * buckets between the other scripts.
 */
final class LabelIndex {
    private static final String ELLIPSIS = "…";

    /** One script: its labels and its letters in alphabetical order (labels among them). */
    private record Script(String languages, String labels, String letters) {
        /** The letters of {@code s} as code points. */
        static int[] cps(String s) {
            return s.codePoints().toArray();
        }
    }

    // ICU's index labels of the label locales (ContactLocaleUtils' sDefaultLabelLocales), and the
    // letters that sort between them.
    private static final Script LATIN = new Script("",
            "ABCDEFGHIJKLMNOPQRSTUVWXYZ", "ABCDEFGHIJKLMNOPQRSTUVWXYZ");
    private static final Script GREEK = new Script("el",
            "ΑΒΓΔΕΖΗΘΙΚΛΜΝΞΟΠΡΣΤΥΦΧΨΩ", "ΑΒΓΔΕΖΗΘΙΚΛΜΝΞΟΠΡΣΤΥΦΧΨΩ");
    // Ukrainian's and Serbian's labels, complementary supersets of Russian's.
    private static final Script CYRILLIC = new Script("ru uk sr be bg mk",
            "АБВГҐДЂЕЄЖЗИІЇЙЈКЛЉМНЊОПРСТЋУФХЦЧЏШЩЮЯ",
            "АБВГҐДЂЕЁЄЖЗЅИІЇЙЈКЛЉМНЊОПРСТЋЌУЎФХЦЧЏШЩЪЫЬЭЮЯ");
    private static final Script HEBREW = new Script("he iw",
            "אבגדהוזחטיכלמנסעפצקרשת", "אבגדהוזחטיכלמנסעפצקרשת");
    private static final Script ARABIC = new Script("ar fa ur",
            "ابتثجحخدذرزسشصضطظعغفقكلمنهوي", "ابتثجحخدذرزسشصضطظعغفقكلمنهوي");
    private static final Script THAI = new Script("th",
            "กขฃคฅฆงจฉชซฌญฎฏฐฑฒณดตถทธนบปผฝพฟภมยรฤลฦวศษสหฬอฮ",
            "กขฃคฅฆงจฉชซฌญฎฏฐฑฒณดตถทธนบปผฝพฟภมยรฤลฦวศษสหฬอฮ");
    private static final Script HANGUL = new Script("ko",
            "ㄱㄴㄷㄹㅁㅂㅅㅇㅈㅊㅋㅌㅍㅎ", "ㄱㄴㄷㄹㅁㅂㅅㅇㅈㅊㅋㅌㅍㅎ");
    private static final Script KANA = new Script("ja",
            "あかさたなはまやらわ", "あかさたなはまやらわ");
    /** ICU's root order of the scripts. */
    private static final Script[] ROOT_ORDER =
            {LATIN, GREEK, CYRILLIC, HEBREW, ARABIC, THAI, HANGUL, KANA};

    /** Hangul's initial consonants (choseong) as their compatibility jamo labels. */
    private static final String CHOSEONG = "ㄱㄱㄴㄷㄷㄹㅁㅂㅂㅅㅅㅇㅈㅈㅊㅋㅌㅍㅎ";

    /** A bucket: its label. */
    record Bucket(String getLabel) {}

    private final List<String> mLabels = new ArrayList<>();
    /** Each script's first bucket, or -1. */
    private final int[] mFirst = new int[ROOT_ORDER.length];
    /** The inflow bucket after a Kana primary script, where Han goes, or -1. */
    private final int mHanBucket;

    LabelIndex(List<Locale> locales) {
        java.util.Arrays.fill(mFirst, -1);
        mLabels.add(ELLIPSIS);
        final Script primary = scriptOf(locales.get(0));
        add(primary);
        int han = -1;
        if (primary == HANGUL || primary == KANA) {
            if (primary == KANA) {
                han = mLabels.size();
            }
            mLabels.add(ELLIPSIS);
        }
        mHanBucket = han;
        for (Script s : ROOT_ORDER) {
            for (Locale locale : locales) {
                if (scriptOf(locale) == s) {
                    add(s);
                    break;
                }
            }
        }
        mLabels.add(ELLIPSIS);
    }

    private void add(Script s) {
        final int i = java.util.Arrays.asList(ROOT_ORDER).indexOf(s);
        if (mFirst[i] >= 0) {
            return;
        }
        mFirst[i] = mLabels.size();
        s.labels().codePoints().forEach(c -> mLabels.add(new String(Character.toChars(c))));
    }

    private static Script scriptOf(Locale locale) {
        final String language = locale.getLanguage();
        for (Script s : ROOT_ORDER) {
            if (!s.languages().isEmpty() && (" " + s.languages() + " ")
                    .contains(" " + language + " ")) {
                return s;
            }
        }
        return LATIN;
    }

    int getBucketCount() {
        return mLabels.size();
    }

    Bucket getBucket(int index) {
        return new Bucket(mLabels.get(index));
    }

    /** The bucket of {@code name} (see the class docs). */
    int getBucketIndex(String name) {
        int offset = 0;
        // Thai's leading vowels sort by the consonant after them.
        while (offset < name.length()) {
            final int c = name.codePointAt(offset);
            if (c < 0x0E40 || c > 0x0E44) {
                break;
            }
            offset += Character.charCount(c);
        }
        if (offset >= name.length()) {
            return 0;
        }
        int c = name.codePointAt(offset);
        if (c >= 0xAC00 && c <= 0xD7A3) {
            c = CHOSEONG.charAt((c - 0xAC00) / 588);
        } else if (c >= 0x1100 && c <= 0x1112) {
            c = CHOSEONG.charAt(c - 0x1100);
        } else if (c >= 0x1161 && c <= 0x11FF) {
            c = 'ㅎ'; // Medial vowels and finals sort after every initial consonant.
        } else if (c >= 0x30A1 && c <= 0x30F6) {
            c -= 0x60; // Katakana as hiragana.
        }
        if (c >= 0x3041 && c <= 0x3096) {
            return label(KANA, kanaRow(c));
        }
        if (Character.UnicodeScript.of(c) == Character.UnicodeScript.HAN) {
            return mHanBucket >= 0 ? mHanBucket : mLabels.size() - 1;
        }
        final int letter = fold(c);
        for (Script s : ROOT_ORDER) {
            final int[] letters = Script.cps(s.letters());
            for (int i = letters.length - 1; i >= 0; i--) {
                if (letters[i] == letter) {
                    // The last label at or before this letter.
                    for (int j = i; j >= 0; j--) {
                        if (s.labels().indexOf(new String(Character.toChars(letters[j]))) >= 0) {
                            return label(s, letters[j]);
                        }
                    }
                }
            }
        }
        return Character.isLetter(c) ? mLabels.size() - 1 : 0;
    }

    /** The bucket of label {@code c} of {@code s}, or the overflow bucket. */
    private int label(Script s, int c) {
        final int first = mFirst[java.util.Arrays.asList(ROOT_ORDER).indexOf(s)];
        if (first < 0) {
            return mLabels.size() - 1;
        }
        return first + s.labels().codePointCount(0,
                s.labels().indexOf(new String(Character.toChars(c))));
    }

    /** The row label of hiragana {@code c}. */
    private static int kanaRow(int c) {
        final int[] starts = {0x3041, 0x304B, 0x3055, 0x305F, 0x306A, 0x306F, 0x307E, 0x3083,
                0x3089, 0x308E};
        int row = 0;
        while (row + 1 < starts.length && c >= starts[row + 1]) {
            row++;
        }
        return KANA.labels().charAt(row);
    }

    /**
     * {@code c} as the letter it sorts as: its own when it is a letter of a script, else without
     * accents, in upper case, final forms as their letters.
     */
    private static int fold(int c) {
        final int upper = Character.toUpperCase(c);
        for (Script s : ROOT_ORDER) {
            if (s.letters().indexOf(new String(Character.toChars(c))) >= 0) {
                return c;
            }
            if (s.letters().indexOf(new String(Character.toChars(upper))) >= 0) {
                return upper;
            }
        }
        switch (c) {
            case 'ß': return 'S';
            case 'æ': case 'Æ': return 'A';
            case 'ø': case 'Ø': case 'œ': case 'Œ': return 'O';
            case 'ł': case 'Ł': return 'L';
            case 'đ': case 'Đ': case 'ð': case 'Ð': return 'D';
            case 'þ': case 'Þ': return 'T';
            case 'ς': return 'Σ';
            case 'ך': return 'כ';
            case 'ם': return 'מ';
            case 'ן': return 'נ';
            case 'ף': return 'פ';
            case 'ץ': return 'צ';
            case 'آ': case 'أ': case 'إ': case 'ٱ': return 'ا';
            case 'ة': return 'ه';
            case 'ى': case 'ئ': case 'ی': return 'ي';
            case 'ؤ': return 'و';
            case 'ک': return 'ك';
            default: break;
        }
        final String base = Normalizer.normalize(new String(Character.toChars(c)),
                Normalizer.Form.NFD).replaceAll("\\p{M}", "").toUpperCase(Locale.ROOT);
        if (base.isEmpty()) {
            return c;
        }
        final int folded = base.codePointAt(0);
        return folded != c ? fold(folded) : c;
    }
}
