#!/bin/sh
# Fetches the bundled fonts into target/framework/fonts/ from AOSP at android-15.0.0_r36: the
# font files the platform's frameworks/base/data/fonts/fonts.xml names, so text measures and
# looks the same on every host:
#   external/roboto-fonts      Roboto-Regular.ttf (variable: sans-serif, sans-serif-condensed),
#                              Apache-2.0
#   frameworks/base/data/fonts DroidSansMono.ttf (monospace), Apache-2.0
#   external/google-fonts      the named families (serif-monospace, casual, cursive,
#                              sans-serif-smallcaps, source-sans-pro): OFL-1.1, Coming Soon
#                              Apache-2.0
#   external/noto-fonts        serif (Noto Serif) and the fallback chain (every script family,
#                              Noto Sans CJK, the color emoji and symbol fonts): OFL-1.1
# Left out: the compact ("UI") variants and serif-only fallbacks (sans-serif and serif text
# both fall back to the default variant's fonts), Noto Serif CJK (26 MB) and the legacy
# bitmap emoji. The emoji are version 2.042, as release builds configure them
# (RELEASE_PACKAGE_EMOJI_FONT_VERSION; the tree's default is 2.047). Each source's license is
# copied alongside. Files are fetched one by one through gitiles (?format=TEXT, base64), four
# at a time, which is far smaller than the repositories' archives, and kept until removed.
# About 49 MB (Noto Sans CJK 32 MB of it).
#
# Also the hyphenation patterns Android ships in /system/usr/hyphen-data, into
# $out/hyphen-data/: external/hyphenation-patterns' TeX-format sources (hyph-*.pat.txt,
# .chr.txt, .hyp.txt) compiled to minikin's binary .hyb files by minikin's
# tools/mk_hyb_file.py (needs python3; without it hyphenation only breaks at soft hyphens),
# each with its license (hyph-*.lic.txt). Only the permissively licensed patterns (MIT, BSD,
# Unicode, Unlicense and similar); the LGPL and MPL ones (hu, hy, lv, ru, sv) are left out.
# About 1.6 MB.
set -eu
cd "$(dirname "$0")/../.."
tag=android-15.0.0_r36
out=target/framework/fonts

# project path name; N is platform/external/noto-fonts, G platform/external/google-fonts.
files='
platform/external/roboto-fonts Roboto-Regular.ttf Roboto-Regular.ttf
platform/external/roboto-fonts NOTICE NOTICE.roboto
platform/frameworks/base data/fonts/DroidSansMono.ttf DroidSansMono.ttf
platform/frameworks/base data/fonts/NOTICE NOTICE.droid
G/cutive-mono CutiveMono.ttf CutiveMono.ttf
G/cutive-mono LICENSE LICENSE.cutive-mono
G/coming-soon ComingSoon.ttf ComingSoon.ttf
G/coming-soon LICENSE LICENSE.coming-soon
G/dancing-script DancingScript-Regular.ttf DancingScript-Regular.ttf
G/dancing-script LICENSE LICENSE.dancing-script
G/carrois-gothic-sc CarroisGothicSC-Regular.ttf CarroisGothicSC-Regular.ttf
G/carrois-gothic-sc LICENSE LICENSE.carrois-gothic-sc
G/source-sans-pro SourceSansPro-Regular.ttf SourceSansPro-Regular.ttf
G/source-sans-pro SourceSansPro-Italic.ttf SourceSansPro-Italic.ttf
G/source-sans-pro SourceSansPro-SemiBold.ttf SourceSansPro-SemiBold.ttf
G/source-sans-pro SourceSansPro-SemiBoldItalic.ttf SourceSansPro-SemiBoldItalic.ttf
G/source-sans-pro SourceSansPro-Bold.ttf SourceSansPro-Bold.ttf
G/source-sans-pro SourceSansPro-BoldItalic.ttf SourceSansPro-BoldItalic.ttf
G/source-sans-pro LICENSE LICENSE.source-sans-pro
N notoserif/NOTICE NOTICE.noto
N emoji-compat/LICENSE_OFL LICENSE.noto-emoji
N emoji-compat/LICENSE_UNICODE LICENSE_UNICODE.noto-emoji
N notoserif/NotoSerif-Regular.ttf NotoSerif-Regular.ttf
N notoserif/NotoSerif-Bold.ttf NotoSerif-Bold.ttf
N notoserif/NotoSerif-Italic.ttf NotoSerif-Italic.ttf
N notoserif/NotoSerif-BoldItalic.ttf NotoSerif-BoldItalic.ttf
N notonaskharabic/NotoNaskhArabic-Regular.ttf NotoNaskhArabic-Regular.ttf
N notonaskharabic/NotoNaskhArabic-Bold.ttf NotoNaskhArabic-Bold.ttf
N notosansethiopic/NotoSansEthiopic-VF.ttf NotoSansEthiopic-VF.ttf
N notosanshebrew/1.04/NotoSansHebrew-Regular.ttf NotoSansHebrew-Regular.ttf
N notosanshebrew/1.04/NotoSansHebrew-Bold.ttf NotoSansHebrew-Bold.ttf
N notosansthai/NotoSansThai-Regular.ttf NotoSansThai-Regular.ttf
N notosansthai/NotoSansThai-Bold.ttf NotoSansThai-Bold.ttf
N notosansarmenian/NotoSansArmenian-VF.ttf NotoSansArmenian-VF.ttf
N notosansgeorgian/NotoSansGeorgian-VF.ttf NotoSansGeorgian-VF.ttf
N notosansdevanagari/NotoSansDevanagari-VF.ttf NotoSansDevanagari-VF.ttf
N notosansgujarati/NotoSansGujarati-Regular.ttf NotoSansGujarati-Regular.ttf
N notosansgujarati/NotoSansGujarati-Bold.ttf NotoSansGujarati-Bold.ttf
N notosansgurmukhi/NotoSansGurmukhi-VF.ttf NotoSansGurmukhi-VF.ttf
N notosanstamil/NotoSansTamil-VF.ttf NotoSansTamil-VF.ttf
N notosansmalayalam/NotoSansMalayalam-VF.ttf NotoSansMalayalam-VF.ttf
N notosansbengali/NotoSansBengali-VF.ttf NotoSansBengali-VF.ttf
N notosanstelugu/NotoSansTelugu-VF.ttf NotoSansTelugu-VF.ttf
N notosanskannada/NotoSansKannada-VF.ttf NotoSansKannada-VF.ttf
N notosansoriya/NotoSansOriya-Regular.ttf NotoSansOriya-Regular.ttf
N notosansoriya/NotoSansOriya-Bold.ttf NotoSansOriya-Bold.ttf
N notosanssinhala/NotoSansSinhala-VF.ttf NotoSansSinhala-VF.ttf
N notosanskhmer/1.901/NotoSansKhmer-VF.ttf NotoSansKhmer-VF.ttf
N notosanslao/NotoSansLao-Regular.ttf NotoSansLao-Regular.ttf
N notosanslao/NotoSansLao-Bold.ttf NotoSansLao-Bold.ttf
N notosansmyanmar/NotoSansMyanmar-Regular.otf NotoSansMyanmar-Regular.otf
N notosansmyanmar/NotoSansMyanmar-Medium.otf NotoSansMyanmar-Medium.otf
N notosansmyanmar/NotoSansMyanmar-Bold.otf NotoSansMyanmar-Bold.otf
N notosansthaana/NotoSansThaana-Regular.ttf NotoSansThaana-Regular.ttf
N notosansthaana/NotoSansThaana-Bold.ttf NotoSansThaana-Bold.ttf
N notosanscham/NotoSansCham-Regular.ttf NotoSansCham-Regular.ttf
N notosanscham/NotoSansCham-Bold.ttf NotoSansCham-Bold.ttf
N notoserifahom/NotoSansAhom-Regular.otf NotoSansAhom-Regular.otf
N notosansadlam/NotoSansAdlam-VF.ttf NotoSansAdlam-VF.ttf
N notosansavestan/NotoSansAvestan-Regular.ttf NotoSansAvestan-Regular.ttf
N notosansbalinese/NotoSansBalinese-Regular.ttf NotoSansBalinese-Regular.ttf
N notosansbamum/NotoSansBamum-Regular.ttf NotoSansBamum-Regular.ttf
N notosansbatak/NotoSansBatak-Regular.ttf NotoSansBatak-Regular.ttf
N notosansbrahmi/NotoSansBrahmi-Regular.ttf NotoSansBrahmi-Regular.ttf
N notosansbuginese/NotoSansBuginese-Regular.ttf NotoSansBuginese-Regular.ttf
N notosansbuhid/NotoSansBuhid-Regular.ttf NotoSansBuhid-Regular.ttf
N notosanscanadianaboriginal/NotoSansCanadianAboriginal-Regular.ttf NotoSansCanadianAboriginal-Regular.ttf
N notosanscarian/NotoSansCarian-Regular.ttf NotoSansCarian-Regular.ttf
N notosanschakma/NotoSansChakma-Regular.otf NotoSansChakma-Regular.otf
N notosanscherokee/NotoSansCherokee-Regular.ttf NotoSansCherokee-Regular.ttf
N notosanscoptic/NotoSansCoptic-Regular.ttf NotoSansCoptic-Regular.ttf
N notosanscuneiform/NotoSansCuneiform-Regular.ttf NotoSansCuneiform-Regular.ttf
N notosanscypriot/NotoSansCypriot-Regular.ttf NotoSansCypriot-Regular.ttf
N notosansdeseret/NotoSansDeseret-Regular.ttf NotoSansDeseret-Regular.ttf
N notosansegyptianhieroglyphs/NotoSansEgyptianHieroglyphs-Regular.ttf NotoSansEgyptianHieroglyphs-Regular.ttf
N notosanselbasan/NotoSansElbasan-Regular.otf NotoSansElbasan-Regular.otf
N notosansglagolitic/NotoSansGlagolitic-Regular.ttf NotoSansGlagolitic-Regular.ttf
N notosansgothic/NotoSansGothic-Regular.ttf NotoSansGothic-Regular.ttf
N notosanshanunoo/NotoSansHanunoo-Regular.ttf NotoSansHanunoo-Regular.ttf
N notosansimperialaramaic/NotoSansImperialAramaic-Regular.ttf NotoSansImperialAramaic-Regular.ttf
N notosansinscriptionalpahlavi/NotoSansInscriptionalPahlavi-Regular.ttf NotoSansInscriptionalPahlavi-Regular.ttf
N notosansinscriptionalparthian/NotoSansInscriptionalParthian-Regular.ttf NotoSansInscriptionalParthian-Regular.ttf
N notosansjavanese/NotoSansJavanese-Regular.otf NotoSansJavanese-Regular.otf
N notosanskaithi/NotoSansKaithi-Regular.ttf NotoSansKaithi-Regular.ttf
N notosanskayahli/NotoSansKayahLi-Regular.ttf NotoSansKayahLi-Regular.ttf
N notosanskharoshthi/NotoSansKharoshthi-Regular.ttf NotoSansKharoshthi-Regular.ttf
N notosanslepcha/NotoSansLepcha-Regular.ttf NotoSansLepcha-Regular.ttf
N notosanslimbu/NotoSansLimbu-Regular.ttf NotoSansLimbu-Regular.ttf
N notosanslinearb/NotoSansLinearB-Regular.ttf NotoSansLinearB-Regular.ttf
N notosanslisu/NotoSansLisu-Regular.ttf NotoSansLisu-Regular.ttf
N notosanslycian/NotoSansLycian-Regular.ttf NotoSansLycian-Regular.ttf
N notosanslydian/NotoSansLydian-Regular.ttf NotoSansLydian-Regular.ttf
N notosansmandaic/NotoSansMandaic-Regular.ttf NotoSansMandaic-Regular.ttf
N notosansmeeteimayek/NotoSansMeeteiMayek-Regular.ttf NotoSansMeeteiMayek-Regular.ttf
N notosansnewtailue/NotoSansNewTaiLue-Regular.ttf NotoSansNewTaiLue-Regular.ttf
N notosansnko_todelist/NotoSansNKo-Regular.ttf NotoSansNKo-Regular.ttf
N notosansogham/NotoSansOgham-Regular.ttf NotoSansOgham-Regular.ttf
N notosansolchiki/NotoSansOlChiki-Regular.ttf NotoSansOlChiki-Regular.ttf
N notosansolditalic/NotoSansOldItalic-Regular.ttf NotoSansOldItalic-Regular.ttf
N notosansoldpersian/NotoSansOldPersian-Regular.ttf NotoSansOldPersian-Regular.ttf
N notosansoldsoutharabian/NotoSansOldSouthArabian-Regular.ttf NotoSansOldSouthArabian-Regular.ttf
N notosansoldturkic/NotoSansOldTurkic-Regular.ttf NotoSansOldTurkic-Regular.ttf
N notosansosage/NotoSansOsage-Regular.ttf NotoSansOsage-Regular.ttf
N notosansosmanya/NotoSansOsmanya-Regular.ttf NotoSansOsmanya-Regular.ttf
N notosansphoenician/NotoSansPhoenician-Regular.ttf NotoSansPhoenician-Regular.ttf
N notosansrejang/NotoSansRejang-Regular.ttf NotoSansRejang-Regular.ttf
N notosansrunic/NotoSansRunic-Regular.ttf NotoSansRunic-Regular.ttf
N notosanssamaritan/NotoSansSamaritan-Regular.ttf NotoSansSamaritan-Regular.ttf
N notosanssaurashtra/NotoSansSaurashtra-Regular.ttf NotoSansSaurashtra-Regular.ttf
N notosansshavian/NotoSansShavian-Regular.ttf NotoSansShavian-Regular.ttf
N notosanssundanese/NotoSansSundanese-Regular.ttf NotoSansSundanese-Regular.ttf
N notosanssylotinagri/NotoSansSylotiNagri-Regular.ttf NotoSansSylotiNagri-Regular.ttf
N notosanssyriac/NotoSansSyriacEstrangela-Regular.ttf NotoSansSyriacEstrangela-Regular.ttf
N notosanssyriac/NotoSansSyriacEastern-Regular.ttf NotoSansSyriacEastern-Regular.ttf
N notosanssyriac/NotoSansSyriacWestern-Regular.ttf NotoSansSyriacWestern-Regular.ttf
N notosanstagalog/NotoSansTagalog-Regular.ttf NotoSansTagalog-Regular.ttf
N notosanstagbanwa/NotoSansTagbanwa-Regular.ttf NotoSansTagbanwa-Regular.ttf
N notosanstaitham/NotoSansTaiTham-Regular.ttf NotoSansTaiTham-Regular.ttf
N notosanstaiviet/NotoSansTaiViet-Regular.ttf NotoSansTaiViet-Regular.ttf
N notoseriftibetan/NotoSerifTibetan-VF.ttf NotoSerifTibetan-VF.ttf
N notosanstifinagh/NotoSansTifinagh-Regular.otf NotoSansTifinagh-Regular.otf
N notosansugaritic/NotoSansUgaritic-Regular.ttf NotoSansUgaritic-Regular.ttf
N notosansvai/NotoSansVai-Regular.ttf NotoSansVai-Regular.ttf
N notosanssymbols/NotoSansSymbols-Regular-Subsetted.ttf NotoSansSymbols-Regular-Subsetted.ttf
N notosanscjk/NotoSansCJK-wght-400-900.otf.ttc NotoSansCJK-Regular.ttc
N notoserifhentaigana/NotoSerifHentaigana.ttf NotoSerifHentaigana.ttf
N emoji-compat/font/2.042/Noto-COLRv1-noflags.ttf NotoColorEmoji.ttf
N emoji-compat/font/2.042/NotoColorEmoji-flagsonly.ttf NotoColorEmojiFlags.ttf
N notosanssymbols/NotoSansSymbols-Regular-Subsetted2.ttf NotoSansSymbols-Regular-Subsetted2.ttf
N notosanstaile/NotoSansTaiLe-Regular.ttf NotoSansTaiLe-Regular.ttf
N notosansyi/NotoSansYi-Regular.ttf NotoSansYi-Regular.ttf
N notosansmongolian/NotoSansMongolian-Regular.ttf NotoSansMongolian-Regular.ttf
N notosansphagspa/NotoSansPhagsPa-Regular.ttf NotoSansPhagsPa-Regular.ttf
N notosansanatolianhieroglyphs/NotoSansAnatolianHieroglyphs-Regular.otf NotoSansAnatolianHieroglyphs-Regular.otf
N notosansbassavah/NotoSansBassaVah-Regular.otf NotoSansBassaVah-Regular.otf
N notosansbhaiksuki/NotoSansBhaiksuki-Regular.otf NotoSansBhaiksuki-Regular.otf
N notosanshatran/NotoSansHatran-Regular.otf NotoSansHatran-Regular.otf
N notosanslineara/NotoSansLinearA-Regular.otf NotoSansLinearA-Regular.otf
N notosansmanichaean/NotoSansManichaean-Regular.otf NotoSansManichaean-Regular.otf
N notosansmarchen/NotoSansMarchen-Regular.otf NotoSansMarchen-Regular.otf
N notosansmeroitic/NotoSansMeroitic-Regular.otf NotoSansMeroitic-Regular.otf
N notosansmiao/NotoSansMiao-Regular.otf NotoSansMiao-Regular.otf
N notosansmro/NotoSansMro-Regular.otf NotoSansMro-Regular.otf
N notosansmultani/NotoSansMultani-Regular.otf NotoSansMultani-Regular.otf
N notosansnabataean/NotoSansNabataean-Regular.otf NotoSansNabataean-Regular.otf
N notosansnewa/NotoSansNewa-Regular.otf NotoSansNewa-Regular.otf
N notosansoldnortharabian/NotoSansOldNorthArabian-Regular.otf NotoSansOldNorthArabian-Regular.otf
N notosansoldpermic/NotoSansOldPermic-Regular.otf NotoSansOldPermic-Regular.otf
N notosanspahawhhmong/NotoSansPahawhHmong-Regular.otf NotoSansPahawhHmong-Regular.otf
N notosanspalmyrene/NotoSansPalmyrene-Regular.otf NotoSansPalmyrene-Regular.otf
N notosanspaucinhau/NotoSansPauCinHau-Regular.otf NotoSansPauCinHau-Regular.otf
N notosanssharada/NotoSansSharada-Regular.otf NotoSansSharada-Regular.otf
N notosanssorasompeng/NotoSansSoraSompeng-Regular.otf NotoSansSoraSompeng-Regular.otf
N notosansgunjalagondi/NotoSansGunjalaGondi-Regular.otf NotoSansGunjalaGondi-Regular.otf
N notosanshanifirohingya/NotoSansHanifiRohingya-Regular.otf NotoSansHanifiRohingya-Regular.otf
N notosanskhojki/NotoSansKhojki-Regular.otf NotoSansKhojki-Regular.otf
N notosansmasaramgondi/NotoSansMasaramGondi-Regular.otf NotoSansMasaramGondi-Regular.otf
N notosanswancho/NotoSansWancho-Regular.otf NotoSansWancho-Regular.otf
N notosanswarangciti/NotoSansWarangCiti-Regular.otf NotoSansWarangCiti-Regular.otf
N notosansgrantha/NotoSansGrantha-Regular.ttf NotoSansGrantha-Regular.ttf
N notosansmodi/NotoSansModi-Regular.ttf NotoSansModi-Regular.ttf
N notoserifdogra/NotoSerifDogra-Regular.ttf NotoSerifDogra-Regular.ttf
N notosansmedefaidrin/NotoSansMedefaidrin-VF.ttf NotoSansMedefaidrin-VF.ttf
N notosanssoyombo/NotoSansSoyombo-VF.ttf NotoSansSoyombo-VF.ttf
N notosanstakri/NotoSansTakri-VF.ttf NotoSansTakri-VF.ttf
N notoserifnyiakengpuachuehmong/NotoSerifNyiakengPuachueHmong-VF.ttf NotoSerifNyiakengPuachueHmong-VF.ttf
N notoserifyezidi/NotoSerifYezidi-VF.ttf NotoSerifYezidi-VF.ttf
'

mkdir -p "$out"
fetch() { # project path name (fails at once if path does not exist)
    [ -s "$out/$3" ] && return 0
    case $1 in
        N) project=platform/external/noto-fonts ;;
        G/*) project=platform/external/google-fonts/${1#G/} ;;
        *) project=$1 ;;
    esac
    i=0
    until code=$(curl -sSL --retry 5 -o "$out/$3.b64" -w '%{http_code}' \
        "https://android.googlesource.com/$project/+/refs/tags/$tag/$2?format=TEXT") \
        && [ "$code" = 200 ]; do
        # Not there: no use retrying.
        [ "$code" = 404 ] && { rm -f "$out/$3.b64"; return 1; }
        i=$((i + 1))
        [ $i -lt 5 ] || { echo "fonts: could not fetch $2" >&2; return 1; }
        sleep $((i * 5))
    done
    base64 -d "$out/$3.b64" > "$out/$3.tmp"
    rm "$out/$3.b64"
    mv "$out/$3.tmp" "$out/$3"
}
# The loop runs in the pipeline's subshell, which owns the fetches: wait there, or the check
# below runs while the last ones are still downloading.
echo "$files" | {
    while read -r project path name; do
        [ -n "$project" ] || continue
        fetch "$project" "$path" "$name" &
        # Four at a time: gitiles throttles bursts.
        while [ "$(jobs -p | wc -l)" -ge 4 ]; do sleep 0.2; done
    done
    wait
}
missing=$(echo "$files" | while read -r project path name; do
    [ -z "$project" ] || [ -s "$out/$name" ] || echo "$name"
done)
[ -z "$missing" ] || { echo "fonts: missing" $missing >&2; exit 1; }

# The platform's fonts.xml, kept to what is bundled: a <font> whose file is not here is left
# out, then a family with no fonts left, then an alias of a family left out. The sandbox
# shows it at /system/etc/fonts.xml, beside the fonts at /system/fonts, where apps that list
# the system fonts read it (YouTube, Spotify, Read You).
mkdir -p target/framework/fonts-src
fetch platform/frameworks/base data/fonts/fonts.xml ../fonts-src/fonts.xml
ls "$out" | awk '
    NR == FNR { have[$0] = 1; next }
    # A comment between families, passed on (it may name <family> in its text).
    !infam && (comment || /<!--/) { comment = !/-->/; out($0); next }
    /<family[ >]/ { infam = 1; fam = head = $0; kept = 0; next }
    infam && /<font[ >]/ { infont = 1; font = "" }
    infont {
        font = font == "" ? $0 : font "\n" $0
        if (!/<\/font>/) next
        infont = 0
        if (match(font, /[A-Za-z0-9_.-]+\.(ttf|otf|ttc)/) && (substr(font, RSTART, RLENGTH) in have)) {
            fam = fam "\n" font
            kept++
        }
        next
    }
    infam {
        fam = fam "\n" $0
        if (!/<\/family>/) next
        infam = 0
        if (kept) {
            out(fam)
            if (match(head, / name="[^"]*"/)) named[substr(head, RSTART + 7, RLENGTH - 8)] = 1
        }
        next
    }
    /<alias / {
        if (match($0, /to="[^"]*"/) && (substr($0, RSTART + 4, RLENGTH - 5) in named)) out($0)
        next
    }
    { out($0) }
    # Runs of blank lines, where families were left out, become one.
    function out(s) {
        if (s ~ /^[ \t]*$/ && blank) return
        blank = s ~ /^[ \t]*$/
        print s
    }
' - target/framework/fonts-src/fonts.xml > "$out/fonts.xml.tmp"
mv "$out/fonts.xml.tmp" "$out/fonts.xml"

# Hyphenation patterns: locale and its directory in platform/external/hyphenation-patterns.
patterns='
af rekenaar/af
as TeX/as
be TeX/be
bg TeX/bg
bn TeX/bn
cs tensojka/cs
cu TeX/cu
cy TeX/cy
da TeX/da
de-1901 TeX/de
de-1996 TeX/de
de-ch-1901 TeX/de
el TeX/el
en-gb TeX/en-GB
en-us TeX/en-US
es TeX/es
et TeX/et
eu TeX/eu
fr TeX/fr
ga TeX/ga
gl TeX/gl
gu TeX/gu
hi TeX/hi
hr TeX/hr
it TeX/it
ka TeX/ka
kn TeX/kn
la TeX/la
lt TeX/lt
ml TeX/ml
mn-cyrl TeX/mn
mr TeX/mr
mul-ethi TeX/am
nb TeX/nb
nl OpenTaal/nl
nn TeX/nn
or TeX/or
pa TeX/pa
pl TeX/pl
pt TeX/pt
sk TeX/sk
sl TeX/sl
ta TeX/ta
te TeX/te
tk TeX/tk
uk TeX/uk
und-ethi TeX/Ethi
'
hyph=$out/hyphen-data
src=target/framework/hyphen-src
if ! command -v python3 > /dev/null; then
    echo "fonts: no python3, hyphenation patterns left out" >&2
else
    mkdir -p "$hyph" "$src"
    fetch platform/frameworks/minikin tools/mk_hyb_file.py ../hyphen-src/mk_hyb_file.py
    echo "$patterns" | { while read -r loc dir; do
        [ -n "$loc" ] || continue
        [ -s "$hyph/hyph-$loc.hyb" ] && [ -s "$hyph/hyph-$loc.lic.txt" ] && continue
        (
            p=platform/external/hyphenation-patterns
            for ext in pat chr lic; do
                fetch $p "$dir/hyph-$loc.$ext.txt" "../hyphen-src/hyph-$loc.$ext.txt" || exit 1
            done
            # Not every locale has exceptions.
            fetch $p "$dir/hyph-$loc.hyp.txt" "../hyphen-src/hyph-$loc.hyp.txt" 2> /dev/null \
                || : > "$src/hyph-$loc.hyp.txt"
            python3 -I "$src/mk_hyb_file.py" "$src/hyph-$loc.pat.txt" "$hyph/hyph-$loc.hyb.tmp" \
                && mv "$hyph/hyph-$loc.hyb.tmp" "$hyph/hyph-$loc.hyb" \
                && cp "$src/hyph-$loc.lic.txt" "$hyph/"
        ) &
        while [ "$(jobs -p | wc -l)" -ge 4 ]; do sleep 0.2; done
    done
    wait
    }
    missing=$(echo "$patterns" | while read -r loc dir; do
        [ -z "$loc" ] || [ -s "$hyph/hyph-$loc.hyb" ] || echo "$loc"
    done)
    [ -z "$missing" ] || { echo "fonts: hyphenation patterns missing for" $missing >&2; exit 1; }
fi
echo "$out: $(ls "$out" | wc -l) files, $(du -sh "$out" | cut -f1)"
