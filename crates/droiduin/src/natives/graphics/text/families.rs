//! The font families of AOSP `frameworks/base/data/fonts/fonts.xml` that Droiduin bundles
//! (`framework/fonts/build.sh`) besides Roboto and Droid Sans Mono: the named families (`serif`,
//! `serif-monospace`, `casual`, ...) and the fallback chain, in `fonts.xml` order. Only the
//! default variant's sans fonts are bundled: the compact ("UI") variants and serif-only fallbacks
//! are not, so serif text falls back to the same fonts as sans-serif.
//!
//! Faces open on first use and stay open ([`open`]). [`fallback`] picks the fallback font for a
//! character as minikin's `FontCollection::getFamilyForChar` scores families: the first family
//! in order that covers it, preferring one of the text's locales in order (so Han follows `ja`,
//! `ko`, `zh-Hans` or `zh-Hant`), at the family's font closest to the requested style.

use std::collections::HashMap;
use std::sync::{LazyLock, Mutex};

use skia_safe::font_arguments::{VariationPosition, variation_position::Coordinate};
use skia_safe::{Data, FontArguments, FourByteTag, Typeface};

use super::{fonts, icu};

/// A `fonts.xml` font: file, collection index, and the style it serves (a variable font's
/// `wght` is set to the weight).
#[derive(Debug, PartialEq)]
pub(crate) struct FontDef {
    pub file: &'static str,
    pub index: u32,
    pub weight: i32,
    pub italic: bool,
}

const fn font(file: &'static str, index: u32, weight: i32, italic: bool) -> FontDef {
    FontDef {
        file,
        index,
        weight,
        italic,
    }
}

// Generated from fonts.xml at android-15.0.0_r36 (families whose files build.sh fetches).
#[rustfmt::skip]
const NAMED: &[(&str, &[FontDef])] = &[
    ("serif", &[font("NotoSerif-Regular.ttf", 0, 400, false), font("NotoSerif-Bold.ttf", 0, 700, false), font("NotoSerif-Italic.ttf", 0, 400, true), font("NotoSerif-BoldItalic.ttf", 0, 700, true)]),
    ("serif-monospace", &[font("CutiveMono.ttf", 0, 400, false)]),
    ("casual", &[font("ComingSoon.ttf", 0, 400, false)]),
    ("cursive", &[font("DancingScript-Regular.ttf", 0, 400, false), font("DancingScript-Regular.ttf", 0, 700, false)]),
    ("sans-serif-smallcaps", &[font("CarroisGothicSC-Regular.ttf", 0, 400, false)]),
    ("source-sans-pro", &[font("SourceSansPro-Regular.ttf", 0, 400, false), font("SourceSansPro-Italic.ttf", 0, 400, true), font("SourceSansPro-SemiBold.ttf", 0, 600, false), font("SourceSansPro-SemiBoldItalic.ttf", 0, 600, true), font("SourceSansPro-Bold.ttf", 0, 700, false), font("SourceSansPro-BoldItalic.ttf", 0, 700, true)]),
];
const FALLBACK: &[(&str, &[FontDef])] = &[
    (
        "und-Arab",
        &[
            font("NotoNaskhArabic-Regular.ttf", 0, 400, false),
            font("NotoNaskhArabic-Bold.ttf", 0, 700, false),
        ],
    ),
    (
        "und-Ethi",
        &[
            font("NotoSansEthiopic-VF.ttf", 0, 400, false),
            font("NotoSansEthiopic-VF.ttf", 0, 500, false),
            font("NotoSansEthiopic-VF.ttf", 0, 600, false),
            font("NotoSansEthiopic-VF.ttf", 0, 700, false),
        ],
    ),
    (
        "und-Hebr",
        &[
            font("NotoSansHebrew-Regular.ttf", 0, 400, false),
            font("NotoSansHebrew-Bold.ttf", 0, 700, false),
        ],
    ),
    (
        "und-Thai",
        &[
            font("NotoSansThai-Regular.ttf", 0, 400, false),
            font("NotoSansThai-Bold.ttf", 0, 700, false),
        ],
    ),
    (
        "und-Armn",
        &[
            font("NotoSansArmenian-VF.ttf", 0, 400, false),
            font("NotoSansArmenian-VF.ttf", 0, 500, false),
            font("NotoSansArmenian-VF.ttf", 0, 600, false),
            font("NotoSansArmenian-VF.ttf", 0, 700, false),
        ],
    ),
    (
        "und-Geor,und-Geok",
        &[
            font("NotoSansGeorgian-VF.ttf", 0, 400, false),
            font("NotoSansGeorgian-VF.ttf", 0, 500, false),
            font("NotoSansGeorgian-VF.ttf", 0, 600, false),
            font("NotoSansGeorgian-VF.ttf", 0, 700, false),
        ],
    ),
    (
        "und-Deva",
        &[
            font("NotoSansDevanagari-VF.ttf", 0, 400, false),
            font("NotoSansDevanagari-VF.ttf", 0, 500, false),
            font("NotoSansDevanagari-VF.ttf", 0, 600, false),
            font("NotoSansDevanagari-VF.ttf", 0, 700, false),
        ],
    ),
    (
        "und-Gujr",
        &[
            font("NotoSansGujarati-Regular.ttf", 0, 400, false),
            font("NotoSansGujarati-Bold.ttf", 0, 700, false),
        ],
    ),
    (
        "und-Guru",
        &[
            font("NotoSansGurmukhi-VF.ttf", 0, 400, false),
            font("NotoSansGurmukhi-VF.ttf", 0, 500, false),
            font("NotoSansGurmukhi-VF.ttf", 0, 600, false),
            font("NotoSansGurmukhi-VF.ttf", 0, 700, false),
        ],
    ),
    (
        "und-Taml",
        &[
            font("NotoSansTamil-VF.ttf", 0, 400, false),
            font("NotoSansTamil-VF.ttf", 0, 500, false),
            font("NotoSansTamil-VF.ttf", 0, 600, false),
            font("NotoSansTamil-VF.ttf", 0, 700, false),
        ],
    ),
    (
        "und-Mlym",
        &[
            font("NotoSansMalayalam-VF.ttf", 0, 400, false),
            font("NotoSansMalayalam-VF.ttf", 0, 500, false),
            font("NotoSansMalayalam-VF.ttf", 0, 600, false),
            font("NotoSansMalayalam-VF.ttf", 0, 700, false),
        ],
    ),
    (
        "und-Beng",
        &[
            font("NotoSansBengali-VF.ttf", 0, 400, false),
            font("NotoSansBengali-VF.ttf", 0, 500, false),
            font("NotoSansBengali-VF.ttf", 0, 600, false),
            font("NotoSansBengali-VF.ttf", 0, 700, false),
        ],
    ),
    (
        "und-Telu",
        &[
            font("NotoSansTelugu-VF.ttf", 0, 400, false),
            font("NotoSansTelugu-VF.ttf", 0, 500, false),
            font("NotoSansTelugu-VF.ttf", 0, 600, false),
            font("NotoSansTelugu-VF.ttf", 0, 700, false),
        ],
    ),
    (
        "und-Knda",
        &[
            font("NotoSansKannada-VF.ttf", 0, 400, false),
            font("NotoSansKannada-VF.ttf", 0, 500, false),
            font("NotoSansKannada-VF.ttf", 0, 600, false),
            font("NotoSansKannada-VF.ttf", 0, 700, false),
        ],
    ),
    (
        "und-Orya",
        &[
            font("NotoSansOriya-Regular.ttf", 0, 400, false),
            font("NotoSansOriya-Bold.ttf", 0, 700, false),
        ],
    ),
    (
        "und-Sinh",
        &[
            font("NotoSansSinhala-VF.ttf", 0, 400, false),
            font("NotoSansSinhala-VF.ttf", 0, 500, false),
            font("NotoSansSinhala-VF.ttf", 0, 600, false),
            font("NotoSansSinhala-VF.ttf", 0, 700, false),
        ],
    ),
    (
        "und-Khmr",
        &[
            font("NotoSansKhmer-VF.ttf", 0, 100, false),
            font("NotoSansKhmer-VF.ttf", 0, 200, false),
            font("NotoSansKhmer-VF.ttf", 0, 300, false),
            font("NotoSansKhmer-VF.ttf", 0, 400, false),
            font("NotoSansKhmer-VF.ttf", 0, 500, false),
            font("NotoSansKhmer-VF.ttf", 0, 600, false),
            font("NotoSansKhmer-VF.ttf", 0, 700, false),
            font("NotoSansKhmer-VF.ttf", 0, 800, false),
            font("NotoSansKhmer-VF.ttf", 0, 900, false),
        ],
    ),
    (
        "und-Laoo",
        &[
            font("NotoSansLao-Regular.ttf", 0, 400, false),
            font("NotoSansLao-Bold.ttf", 0, 700, false),
        ],
    ),
    (
        "und-Mymr",
        &[
            font("NotoSansMyanmar-Regular.otf", 0, 400, false),
            font("NotoSansMyanmar-Medium.otf", 0, 500, false),
            font("NotoSansMyanmar-Bold.otf", 0, 700, false),
        ],
    ),
    (
        "und-Thaa",
        &[
            font("NotoSansThaana-Regular.ttf", 0, 400, false),
            font("NotoSansThaana-Bold.ttf", 0, 700, false),
        ],
    ),
    (
        "und-Cham",
        &[
            font("NotoSansCham-Regular.ttf", 0, 400, false),
            font("NotoSansCham-Bold.ttf", 0, 700, false),
        ],
    ),
    (
        "und-Ahom",
        &[font("NotoSansAhom-Regular.otf", 0, 400, false)],
    ),
    (
        "und-Adlm",
        &[
            font("NotoSansAdlam-VF.ttf", 0, 400, false),
            font("NotoSansAdlam-VF.ttf", 0, 500, false),
            font("NotoSansAdlam-VF.ttf", 0, 600, false),
            font("NotoSansAdlam-VF.ttf", 0, 700, false),
        ],
    ),
    (
        "und-Avst",
        &[font("NotoSansAvestan-Regular.ttf", 0, 400, false)],
    ),
    (
        "und-Bali",
        &[font("NotoSansBalinese-Regular.ttf", 0, 400, false)],
    ),
    (
        "und-Bamu",
        &[font("NotoSansBamum-Regular.ttf", 0, 400, false)],
    ),
    (
        "und-Batk",
        &[font("NotoSansBatak-Regular.ttf", 0, 400, false)],
    ),
    (
        "und-Brah",
        &[font("NotoSansBrahmi-Regular.ttf", 0, 400, false)],
    ),
    (
        "und-Bugi",
        &[font("NotoSansBuginese-Regular.ttf", 0, 400, false)],
    ),
    (
        "und-Buhd",
        &[font("NotoSansBuhid-Regular.ttf", 0, 400, false)],
    ),
    (
        "und-Cans",
        &[font(
            "NotoSansCanadianAboriginal-Regular.ttf",
            0,
            400,
            false,
        )],
    ),
    (
        "und-Cari",
        &[font("NotoSansCarian-Regular.ttf", 0, 400, false)],
    ),
    (
        "und-Cakm",
        &[font("NotoSansChakma-Regular.otf", 0, 400, false)],
    ),
    (
        "und-Cher",
        &[font("NotoSansCherokee-Regular.ttf", 0, 400, false)],
    ),
    (
        "und-Copt",
        &[font("NotoSansCoptic-Regular.ttf", 0, 400, false)],
    ),
    (
        "und-Xsux",
        &[font("NotoSansCuneiform-Regular.ttf", 0, 400, false)],
    ),
    (
        "und-Cprt",
        &[font("NotoSansCypriot-Regular.ttf", 0, 400, false)],
    ),
    (
        "und-Dsrt",
        &[font("NotoSansDeseret-Regular.ttf", 0, 400, false)],
    ),
    (
        "und-Egyp",
        &[font(
            "NotoSansEgyptianHieroglyphs-Regular.ttf",
            0,
            400,
            false,
        )],
    ),
    (
        "und-Elba",
        &[font("NotoSansElbasan-Regular.otf", 0, 400, false)],
    ),
    (
        "und-Glag",
        &[font("NotoSansGlagolitic-Regular.ttf", 0, 400, false)],
    ),
    (
        "und-Goth",
        &[font("NotoSansGothic-Regular.ttf", 0, 400, false)],
    ),
    (
        "und-Hano",
        &[font("NotoSansHanunoo-Regular.ttf", 0, 400, false)],
    ),
    (
        "und-Armi",
        &[font("NotoSansImperialAramaic-Regular.ttf", 0, 400, false)],
    ),
    (
        "und-Phli",
        &[font(
            "NotoSansInscriptionalPahlavi-Regular.ttf",
            0,
            400,
            false,
        )],
    ),
    (
        "und-Prti",
        &[font(
            "NotoSansInscriptionalParthian-Regular.ttf",
            0,
            400,
            false,
        )],
    ),
    (
        "und-Java",
        &[font("NotoSansJavanese-Regular.otf", 0, 400, false)],
    ),
    (
        "und-Kthi",
        &[font("NotoSansKaithi-Regular.ttf", 0, 400, false)],
    ),
    (
        "und-Kali",
        &[font("NotoSansKayahLi-Regular.ttf", 0, 400, false)],
    ),
    (
        "und-Khar",
        &[font("NotoSansKharoshthi-Regular.ttf", 0, 400, false)],
    ),
    (
        "und-Lepc",
        &[font("NotoSansLepcha-Regular.ttf", 0, 400, false)],
    ),
    (
        "und-Limb",
        &[font("NotoSansLimbu-Regular.ttf", 0, 400, false)],
    ),
    (
        "und-Linb",
        &[font("NotoSansLinearB-Regular.ttf", 0, 400, false)],
    ),
    (
        "und-Lisu",
        &[font("NotoSansLisu-Regular.ttf", 0, 400, false)],
    ),
    (
        "und-Lyci",
        &[font("NotoSansLycian-Regular.ttf", 0, 400, false)],
    ),
    (
        "und-Lydi",
        &[font("NotoSansLydian-Regular.ttf", 0, 400, false)],
    ),
    (
        "und-Mand",
        &[font("NotoSansMandaic-Regular.ttf", 0, 400, false)],
    ),
    (
        "und-Mtei",
        &[font("NotoSansMeeteiMayek-Regular.ttf", 0, 400, false)],
    ),
    (
        "und-Talu",
        &[font("NotoSansNewTaiLue-Regular.ttf", 0, 400, false)],
    ),
    (
        "und-Nkoo",
        &[font("NotoSansNKo-Regular.ttf", 0, 400, false)],
    ),
    (
        "und-Ogam",
        &[font("NotoSansOgham-Regular.ttf", 0, 400, false)],
    ),
    (
        "und-Olck",
        &[font("NotoSansOlChiki-Regular.ttf", 0, 400, false)],
    ),
    (
        "und-Ital",
        &[font("NotoSansOldItalic-Regular.ttf", 0, 400, false)],
    ),
    (
        "und-Xpeo",
        &[font("NotoSansOldPersian-Regular.ttf", 0, 400, false)],
    ),
    (
        "und-Sarb",
        &[font("NotoSansOldSouthArabian-Regular.ttf", 0, 400, false)],
    ),
    (
        "und-Orkh",
        &[font("NotoSansOldTurkic-Regular.ttf", 0, 400, false)],
    ),
    (
        "und-Osge",
        &[font("NotoSansOsage-Regular.ttf", 0, 400, false)],
    ),
    (
        "und-Osma",
        &[font("NotoSansOsmanya-Regular.ttf", 0, 400, false)],
    ),
    (
        "und-Phnx",
        &[font("NotoSansPhoenician-Regular.ttf", 0, 400, false)],
    ),
    (
        "und-Rjng",
        &[font("NotoSansRejang-Regular.ttf", 0, 400, false)],
    ),
    (
        "und-Runr",
        &[font("NotoSansRunic-Regular.ttf", 0, 400, false)],
    ),
    (
        "und-Samr",
        &[font("NotoSansSamaritan-Regular.ttf", 0, 400, false)],
    ),
    (
        "und-Saur",
        &[font("NotoSansSaurashtra-Regular.ttf", 0, 400, false)],
    ),
    (
        "und-Shaw",
        &[font("NotoSansShavian-Regular.ttf", 0, 400, false)],
    ),
    (
        "und-Sund",
        &[font("NotoSansSundanese-Regular.ttf", 0, 400, false)],
    ),
    (
        "und-Sylo",
        &[font("NotoSansSylotiNagri-Regular.ttf", 0, 400, false)],
    ),
    (
        "und-Syre",
        &[font("NotoSansSyriacEstrangela-Regular.ttf", 0, 400, false)],
    ),
    (
        "und-Syrn",
        &[font("NotoSansSyriacEastern-Regular.ttf", 0, 400, false)],
    ),
    (
        "und-Syrj",
        &[font("NotoSansSyriacWestern-Regular.ttf", 0, 400, false)],
    ),
    (
        "und-Tglg",
        &[font("NotoSansTagalog-Regular.ttf", 0, 400, false)],
    ),
    (
        "und-Tagb",
        &[font("NotoSansTagbanwa-Regular.ttf", 0, 400, false)],
    ),
    (
        "und-Lana",
        &[font("NotoSansTaiTham-Regular.ttf", 0, 400, false)],
    ),
    (
        "und-Tavt",
        &[font("NotoSansTaiViet-Regular.ttf", 0, 400, false)],
    ),
    (
        "und-Tibt",
        &[
            font("NotoSerifTibetan-VF.ttf", 0, 400, false),
            font("NotoSerifTibetan-VF.ttf", 0, 500, false),
            font("NotoSerifTibetan-VF.ttf", 0, 600, false),
            font("NotoSerifTibetan-VF.ttf", 0, 700, false),
        ],
    ),
    (
        "und-Tfng",
        &[font("NotoSansTifinagh-Regular.otf", 0, 400, false)],
    ),
    (
        "und-Ugar",
        &[font("NotoSansUgaritic-Regular.ttf", 0, 400, false)],
    ),
    (
        "und-Vaii",
        &[font("NotoSansVai-Regular.ttf", 0, 400, false)],
    ),
    (
        "",
        &[font("NotoSansSymbols-Regular-Subsetted.ttf", 0, 400, false)],
    ),
    (
        "zh-Hans",
        &[
            font("NotoSansCJK-Regular.ttc", 2, 100, false),
            font("NotoSansCJK-Regular.ttc", 2, 200, false),
            font("NotoSansCJK-Regular.ttc", 2, 300, false),
            font("NotoSansCJK-Regular.ttc", 2, 400, false),
            font("NotoSansCJK-Regular.ttc", 2, 500, false),
            font("NotoSansCJK-Regular.ttc", 2, 600, false),
            font("NotoSansCJK-Regular.ttc", 2, 700, false),
            font("NotoSansCJK-Regular.ttc", 2, 800, false),
            font("NotoSansCJK-Regular.ttc", 2, 900, false),
        ],
    ),
    (
        "zh-Hant,zh-Bopo",
        &[
            font("NotoSansCJK-Regular.ttc", 3, 100, false),
            font("NotoSansCJK-Regular.ttc", 3, 200, false),
            font("NotoSansCJK-Regular.ttc", 3, 300, false),
            font("NotoSansCJK-Regular.ttc", 3, 400, false),
            font("NotoSansCJK-Regular.ttc", 3, 500, false),
            font("NotoSansCJK-Regular.ttc", 3, 600, false),
            font("NotoSansCJK-Regular.ttc", 3, 700, false),
            font("NotoSansCJK-Regular.ttc", 3, 800, false),
            font("NotoSansCJK-Regular.ttc", 3, 900, false),
        ],
    ),
    (
        "ja",
        &[
            font("NotoSansCJK-Regular.ttc", 0, 100, false),
            font("NotoSansCJK-Regular.ttc", 0, 200, false),
            font("NotoSansCJK-Regular.ttc", 0, 300, false),
            font("NotoSansCJK-Regular.ttc", 0, 400, false),
            font("NotoSansCJK-Regular.ttc", 0, 500, false),
            font("NotoSansCJK-Regular.ttc", 0, 600, false),
            font("NotoSansCJK-Regular.ttc", 0, 700, false),
            font("NotoSansCJK-Regular.ttc", 0, 800, false),
            font("NotoSansCJK-Regular.ttc", 0, 900, false),
        ],
    ),
    (
        "ja",
        &[
            font("NotoSerifHentaigana.ttf", 0, 400, false),
            font("NotoSerifHentaigana.ttf", 0, 700, false),
        ],
    ),
    (
        "ko",
        &[
            font("NotoSansCJK-Regular.ttc", 1, 100, false),
            font("NotoSansCJK-Regular.ttc", 1, 200, false),
            font("NotoSansCJK-Regular.ttc", 1, 300, false),
            font("NotoSansCJK-Regular.ttc", 1, 400, false),
            font("NotoSansCJK-Regular.ttc", 1, 500, false),
            font("NotoSansCJK-Regular.ttc", 1, 600, false),
            font("NotoSansCJK-Regular.ttc", 1, 700, false),
            font("NotoSansCJK-Regular.ttc", 1, 800, false),
            font("NotoSansCJK-Regular.ttc", 1, 900, false),
        ],
    ),
    ("und-Zsye", &[font("NotoColorEmoji.ttf", 0, 400, false)]),
    (
        "und-Zsye",
        &[font("NotoColorEmojiFlags.ttf", 0, 400, false)],
    ),
    (
        "und-Zsym",
        &[font(
            "NotoSansSymbols-Regular-Subsetted2.ttf",
            0,
            400,
            false,
        )],
    ),
    (
        "und-Tale",
        &[font("NotoSansTaiLe-Regular.ttf", 0, 400, false)],
    ),
    ("und-Yiii", &[font("NotoSansYi-Regular.ttf", 0, 400, false)]),
    (
        "und-Mong",
        &[font("NotoSansMongolian-Regular.ttf", 0, 400, false)],
    ),
    (
        "und-Phag",
        &[font("NotoSansPhagsPa-Regular.ttf", 0, 400, false)],
    ),
    (
        "und-Hluw",
        &[font(
            "NotoSansAnatolianHieroglyphs-Regular.otf",
            0,
            400,
            false,
        )],
    ),
    (
        "und-Bass",
        &[font("NotoSansBassaVah-Regular.otf", 0, 400, false)],
    ),
    (
        "und-Bhks",
        &[font("NotoSansBhaiksuki-Regular.otf", 0, 400, false)],
    ),
    (
        "und-Hatr",
        &[font("NotoSansHatran-Regular.otf", 0, 400, false)],
    ),
    (
        "und-Lina",
        &[font("NotoSansLinearA-Regular.otf", 0, 400, false)],
    ),
    (
        "und-Mani",
        &[font("NotoSansManichaean-Regular.otf", 0, 400, false)],
    ),
    (
        "und-Marc",
        &[font("NotoSansMarchen-Regular.otf", 0, 400, false)],
    ),
    (
        "und-Merc",
        &[font("NotoSansMeroitic-Regular.otf", 0, 400, false)],
    ),
    (
        "und-Plrd",
        &[font("NotoSansMiao-Regular.otf", 0, 400, false)],
    ),
    (
        "und-Mroo",
        &[font("NotoSansMro-Regular.otf", 0, 400, false)],
    ),
    (
        "und-Mult",
        &[font("NotoSansMultani-Regular.otf", 0, 400, false)],
    ),
    (
        "und-Nbat",
        &[font("NotoSansNabataean-Regular.otf", 0, 400, false)],
    ),
    (
        "und-Newa",
        &[font("NotoSansNewa-Regular.otf", 0, 400, false)],
    ),
    (
        "und-Narb",
        &[font("NotoSansOldNorthArabian-Regular.otf", 0, 400, false)],
    ),
    (
        "und-Perm",
        &[font("NotoSansOldPermic-Regular.otf", 0, 400, false)],
    ),
    (
        "und-Hmng",
        &[font("NotoSansPahawhHmong-Regular.otf", 0, 400, false)],
    ),
    (
        "und-Palm",
        &[font("NotoSansPalmyrene-Regular.otf", 0, 400, false)],
    ),
    (
        "und-Pauc",
        &[font("NotoSansPauCinHau-Regular.otf", 0, 400, false)],
    ),
    (
        "und-Shrd",
        &[font("NotoSansSharada-Regular.otf", 0, 400, false)],
    ),
    (
        "und-Sora",
        &[font("NotoSansSoraSompeng-Regular.otf", 0, 400, false)],
    ),
    (
        "und-Gong",
        &[font("NotoSansGunjalaGondi-Regular.otf", 0, 400, false)],
    ),
    (
        "und-Rohg",
        &[font("NotoSansHanifiRohingya-Regular.otf", 0, 400, false)],
    ),
    (
        "und-Khoj",
        &[font("NotoSansKhojki-Regular.otf", 0, 400, false)],
    ),
    (
        "und-Gonm",
        &[font("NotoSansMasaramGondi-Regular.otf", 0, 400, false)],
    ),
    (
        "und-Wcho",
        &[font("NotoSansWancho-Regular.otf", 0, 400, false)],
    ),
    (
        "und-Wara",
        &[font("NotoSansWarangCiti-Regular.otf", 0, 400, false)],
    ),
    (
        "und-Gran",
        &[font("NotoSansGrantha-Regular.ttf", 0, 400, false)],
    ),
    (
        "und-Modi",
        &[font("NotoSansModi-Regular.ttf", 0, 400, false)],
    ),
    (
        "und-Dogr",
        &[font("NotoSerifDogra-Regular.ttf", 0, 400, false)],
    ),
    (
        "und-Medf",
        &[
            font("NotoSansMedefaidrin-VF.ttf", 0, 400, false),
            font("NotoSansMedefaidrin-VF.ttf", 0, 500, false),
            font("NotoSansMedefaidrin-VF.ttf", 0, 600, false),
            font("NotoSansMedefaidrin-VF.ttf", 0, 700, false),
        ],
    ),
    (
        "und-Soyo",
        &[
            font("NotoSansSoyombo-VF.ttf", 0, 400, false),
            font("NotoSansSoyombo-VF.ttf", 0, 500, false),
            font("NotoSansSoyombo-VF.ttf", 0, 600, false),
            font("NotoSansSoyombo-VF.ttf", 0, 700, false),
        ],
    ),
    (
        "und-Takr",
        &[
            font("NotoSansTakri-VF.ttf", 0, 400, false),
            font("NotoSansTakri-VF.ttf", 0, 500, false),
            font("NotoSansTakri-VF.ttf", 0, 600, false),
            font("NotoSansTakri-VF.ttf", 0, 700, false),
        ],
    ),
    (
        "und-Hmnp",
        &[
            font("NotoSerifNyiakengPuachueHmong-VF.ttf", 0, 400, false),
            font("NotoSerifNyiakengPuachueHmong-VF.ttf", 0, 500, false),
            font("NotoSerifNyiakengPuachueHmong-VF.ttf", 0, 600, false),
            font("NotoSerifNyiakengPuachueHmong-VF.ttf", 0, 700, false),
        ],
    ),
    (
        "und-Yezi",
        &[
            font("NotoSerifYezidi-VF.ttf", 0, 400, false),
            font("NotoSerifYezidi-VF.ttf", 0, 500, false),
            font("NotoSerifYezidi-VF.ttf", 0, 600, false),
            font("NotoSerifYezidi-VF.ttf", 0, 700, false),
        ],
    ),
];

/// A bundled face: file, collection index, weight.
type FaceKey = (&'static str, u32, i32);

/// Opened faces; `None` for a file that is missing or no font.
static FACES: LazyLock<Mutex<HashMap<FaceKey, Option<Typeface>>>> =
    LazyLock::new(|| Mutex::new(HashMap::new()));

/// Whether the bundled fallback fonts are there (`framework/fonts/build.sh` fetched them).
pub(crate) fn bundled() -> bool {
    fonts::bundled_path(FALLBACK[0].1[0].file).is_some()
}

/// The face of `def`, opened on first use: mapped, not read, and at its weight on a variable
/// font's `wght` axis.
pub(crate) fn open(def: &'static FontDef) -> Option<Typeface> {
    let key = (def.file, def.index, def.weight);
    if let Some(face) = FACES.lock().unwrap_or_else(|e| e.into_inner()).get(&key) {
        return face.clone();
    }
    let face = (|| {
        let data = Data::from_filename(fonts::bundled_path(def.file)?)?;
        let face = fonts::mgr().new_from_data(data, def.index)?;
        let wght = u32::from_be_bytes(*b"wght");
        let variable = face
            .variation_design_parameters()
            .is_some_and(|axes| axes.iter().any(|a| *a.tag == wght));
        if !variable {
            return Some(face);
        }
        let coords = [Coordinate {
            axis: FourByteTag::new(wght),
            value: def.weight as f32,
        }];
        let args = FontArguments::new().set_variation_design_position(VariationPosition {
            coordinates: &coords,
        });
        face.clone_with_arguments(&args)
    })();
    FACES
        .lock()
        .unwrap_or_else(|e| e.into_inner())
        .entry(key)
        .or_insert(face)
        .clone()
}

/// The fonts of named family `name` (a `fonts.xml` family name, not an alias).
pub(crate) fn named(name: &str) -> Option<&'static [FontDef]> {
    NAMED
        .iter()
        .find(|(n, _)| n.eq_ignore_ascii_case(name))
        .map(|(_, fonts)| *fonts)
}

/// Every named family and every fallback family with its `fonts.xml` locales, in order.
pub(crate) fn all() -> impl Iterator<Item = (Option<&'static str>, &'static str, &'static [FontDef])>
{
    NAMED
        .iter()
        .map(|(n, f)| (Some(*n), "", *f))
        .chain(FALLBACK.iter().map(|(l, f)| (None, *l, *f)))
}

/// The font of `fonts` closest to `weight`/`italic`, as minikin matches styles: slant first,
/// then weight distance.
pub(crate) fn closest(fonts: &'static [FontDef], weight: i32, italic: bool) -> &'static FontDef {
    fonts
        .iter()
        .min_by_key(|f| (f.italic != italic, (f.weight - weight).abs()))
        .unwrap_or(&fonts[0])
}

/// A fallback face for character `c` from the chain's non-emoji fonts (the requested font, and
/// the emoji fonts for emoji presentation, were asked first) in style `weight`/`italic` with the text's `locales`, and the style
/// of the font it is (to synthesize the rest); `None` when no bundled font covers it.
pub(crate) fn fallback(
    c: char,
    weight: i32,
    italic: bool,
    locales: &[Box<str>],
) -> Option<(Typeface, i32, bool)> {
    let script = icu::script(c);
    let specific = !matches!(&script, b"Zyyy" | b"Zinh" | b"Zzzz");
    let covers = |fonts: &'static [FontDef]| {
        let def = closest(fonts, weight, italic);
        open(def)
            .filter(|t| t.unichar_to_glyph(c as i32) != 0)
            .map(|t| (t, def.weight, def.italic))
    };
    // Families whose scripts can't hold `c` are skipped unopened; when none of the rest covers
    // it, every family is asked.
    // Emoji fonts are asked by the caller, for emoji presentation only.
    let candidates = |all: bool| {
        FALLBACK.iter().filter(move |(langs, _)| {
            *langs != "und-Zsye" && (all || !specific || writes(langs, &script))
        })
    };
    for all in [false, true] {
        if all && !specific {
            break;
        }
        for locale in locales {
            let found = candidates(all)
                .filter(|(langs, _)| langs.split(',').any(|l| same_language(l, locale)))
                .find_map(|(_, fonts)| covers(fonts));
            if found.is_some() {
                return found;
            }
        }
        if let Some(found) = candidates(all).find_map(|(_, fonts)| covers(fonts)) {
            return Some(found);
        }
    }
    None
}

/// The bundled color emoji fonts, in `fonts.xml` order (emoji, then flags).
pub(crate) fn emoji() -> impl Iterator<Item = &'static FontDef> {
    FALLBACK
        .iter()
        .filter(|(langs, _)| *langs == "und-Zsye")
        .map(|(_, fonts)| &fonts[0])
}

/// Whether a family of `fonts.xml` locales `langs` may write script `script` (ISO 15924):
/// families of a script and the CJK languages say which; others (symbols, emoji, no locale)
/// may hold anything.
fn writes(langs: &str, script: &[u8; 4]) -> bool {
    let mut specific = false;
    for lang in langs.split(',') {
        let scripts: &[&[u8; 4]] = match lang {
            "ja" => &[b"Hani", b"Hira", b"Kana"],
            "ko" => &[b"Hang", b"Hani"],
            "zh-Hans" | "zh-Hant" | "zh-Bopo" => &[b"Hani", b"Bopo"],
            "und-Zsye" | "und-Zsym" | "" => return true,
            l => match l.strip_prefix("und-") {
                Some(s) if s.len() == 4 => {
                    specific = true;
                    if s.as_bytes() == script {
                        return true;
                    }
                    continue;
                }
                _ => return true,
            },
        };
        specific = true;
        if scripts.contains(&script) {
            return true;
        }
    }
    !specific
}

/// Whether a `fonts.xml` locale serves language tag `tag`: same language, and for Chinese the
/// same script (Traditional for Taiwan, Hong Kong and Macau).
pub(crate) fn same_language(locale: &str, tag: &str) -> bool {
    let lang = |t: &str| {
        t.split(['-', '_'])
            .next()
            .unwrap_or("")
            .to_ascii_lowercase()
    };
    if lang(locale) != lang(tag) {
        return false;
    }
    if lang(tag) != "zh" {
        return true;
    }
    let traditional = |t: &str| {
        t.split(['-', '_'])
            .skip(1)
            .any(|s| ["hant", "tw", "hk", "mo"].contains(&s.to_ascii_lowercase().as_str()))
    };
    traditional(locale) == traditional(tag)
}

#[cfg(test)]
mod tests {
    use super::*;

    #[test]
    fn scripts_and_languages() {
        assert!(writes("und-Arab", b"Arab") && !writes("und-Arab", b"Hani"));
        assert!(writes("ja", b"Kana") && !writes("ko", b"Kana"));
        assert!(writes("und-Zsym", b"Latn") && writes("", b"Arab"));
        assert!(same_language(
            "zh-Hant,zh-Bopo".split(',').next().unwrap(),
            "zh-TW"
        ));
        assert!(!same_language("zh-Hans", "zh-HK") && same_language("ja", "ja-JP"));
    }

    #[test]
    fn han_follows_the_locale() {
        if !bundled() {
            eprintln!("skipped: run framework/fonts/build.sh");
            return;
        }
        let index = |locales: &[&str]| {
            let locales: Vec<Box<str>> = locales.iter().map(|l| (*l).into()).collect();
            let (face, ..) = fallback('\u{76F4}', 400, false, &locales).unwrap();
            face.to_existing_font_data().map(|(_, i)| i)
        };
        // fonts.xml: NotoSansCJK index 0 ja, 1 ko, 2 zh-Hans, 3 zh-Hant; zh-Hans by default.
        assert_eq!(index(&["en-US"]), Some(2));
        assert_eq!(index(&["en-US", "ja-JP"]), Some(0));
        assert_eq!(index(&["ko-KR"]), Some(1));
        assert_eq!(index(&["zh-TW"]), Some(3));
        let (arabic, ..) = fallback('\u{0627}', 700, false, &[]).unwrap();
        assert_eq!(arabic.family_name(), "Noto Naskh Arabic");
    }
}
