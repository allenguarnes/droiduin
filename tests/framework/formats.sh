#!/bin/sh
# End-to-end data format test: builds the formats test APK, runs it with `droiduin run` in a
# fresh prefix, and checks its log: SAX through org.xmlpull.v1.sax2.Driver (prefix mappings,
# entities, CDATA) and the default SAXParserFactory (namespace-aware, as on Android), XmlPullParser edge cases (tokens, namespaces, DOCTYPE entities, positions,
# encodings, errors, relaxed mode), org.json round trips and errors, XmlSerializer output (namespaces,
# escaping, indent) and Xml.parse, Formatter file sizes and IP addresses, DateFormat (Android
# patterns, skeletons, locale formats), DateUtils.formatDateTime flags, UrlQuerySanitizer
# (parameters, sanitizers, unescape), Base64 (flags, lenient decode) and its streams (round
# trips per flag, NO_CLOSE, bad input), android.util.JsonReader/JsonWriter (nesting, skipValue,
# lenient mode, number coercion, errors), Xml.asAttributeSet over a
# plain pull parser (number forms, references, lists) and over a resource parser, and the
# android.icu number classes over the JDK (CompactDecimalFormat short/long in en-US, de-DE and
# ja-JP, NumberFormat factories, DecimalFormat patterns, DecimalFormatSymbols, ULocale ids,
# keywords and likely subtags; date skeletons with a capitalization context and time zone,
# style and pattern formats, TimeZone offsets; Calendar fields and week data,
# DateTimePatternGenerator patterns and hour cycles, BreakIterator boundaries and word
# statuses, NumberFormatter precision, sign, compact, units and temperature usage; MeasureFormat
# widths, per-unit and several measures; UnicodeSet patterns, properties, spans and case
# closure; ListFormatter; AlphabeticIndex labels and buckets in en, ru, ja and zh as a country
# picker uses them; ICU-only DecimalFormatSymbols), each line as ICU4J prints it;
# android.text spans and BidiFormatter, and text classification without a classifier
# (TextClassifier.NO_OP, sessions, TextLinks.apply); java.util.regex in Kotlin Regex shapes (a replace lambda reading
# group 1, a lookaround split with no match, group-less group(1) and $1 references).
# Add checks here for: parsers, serializers and text formatters that need no resources
# (json, xml, html, number/date/size formatting).
set -eu
cd "$(dirname "$0")/../.."
# Installs never reach the user's ~/.local/share; keep the gate's own target/ dir.
case ${XDG_DATA_HOME:-} in "$PWD"/target/*) ;; *) export XDG_DATA_HOME="$PWD/target/framework-tests/xdg" ;; esac
# Settings from the store only, never from the desktop running the test.
export DROIDUIN_HOST=none
[ -f target/framework/framework.jar ] || sh framework/build.sh
[ -f target/framework/framework-res.apk ] || sh framework/res/build.sh > /dev/null
sh tests/apks/formats/build.sh > /dev/null
sh tests/build.sh

root=target/framework-tests/formats
apk=tests/apks/formats/build/formats.apk
rm -rf "$root"
log=$(DROIDUIN_ROOT=$root target/debug/droiduin run --framework target/framework \
    -J-Ddroiduin.headless=1 "$apk" 2>&1) || {
    echo "FAIL: droiduin run exited nonzero:" >&2
    echo "$log" >&2
    exit 1
}

got=$(echo "$log" | grep '^D/Formats: ' || true)
want='D/Formats: sax pm(p=urn:p) <|root> <urn:p|p:item n=1> [a&<b>] </p:item> <|item> </item> </root> /pm(p) end factory urn:s|svg urn:p|path
D/Formats: pull tokens=IGN[|]DOC[ r [<!ENTITY e "E">]]IGN[|]STA(r)4@4:6COM[c]PRO[pi d]TEX[t]ENT(e)CDS[<c>]ENT(lt)STA(p:i)END(p:i)STA(j)END(j)STA(k)TEX[ s ]END(k)END(r) ver=1.0 next=<urn:d|null:r d1 ns2 urn:p|a=1A |b=x y\tz>[tE<c><]<urn:p|p:i d2 ns2 empty></i><urn:d|null:j d2 ns2></j><urn:d|null:k d2 ns2>nextText[ s ]</r> a=1A,x y\tz enc=UTF-16LE:é中,ISO-8859-1:é,UTF-8:é err=1:11,1:7,1:6,1:10,1:9 relaxed=v:&x; &
D/Formats: json a=1 b=4,true,true,2.5,true long=9007199254740993 str={"a":1,"b":[true,null,2.5,"x\"y(e)"],"c":{"d":9007199254740993},"e":1,"f":"<\/t>\n","g":9223372036854775807,"h":0.1} indent={|  "k": [|    1,|    {}|  ]|} opt=-1,1,null,1.0 err=No value for missing err2=Value </t>| at f of type java.lang.String cannot be converted to int err3=Expected `:` after bad at character 4 of {bad stringer={"n":3,"l":[false]}
D/Formats: xml doc=<?xml version=`1.0` encoding=`utf-8` standalone=`yes` ?>|<map a:k=`v"&lt;&amp;&#9;` xmlns:a="urn:a">|  <string name="x">a&lt;b&amp;c&gt;(e)</string>|  <n0:e n0:q="1" xmlns:n0="urn:b" /><!-- hi --><![CDATA[x]]]]><![CDATA[>y]]>|</map> writer=<t>&#233;&#128512;</t> utf_8=9 parse=<a1<b0[t] end
D/Formats: formatter 0 B/0 B 899 B/899 B 0.90 kB/0.90 kB 1.50 kB/1.5 kB 10.50 MB/11 MB 123 MB/123 MB -2.05 kB/-2.0 kB ip=192.168.0.1 null=true
D/Formats: dateFormat [2024-03-05 19:08:09] [Tuesday, March 5, 24 7:08 PM at +0000 UTC] [Tue Tue Mar M 3 7 PM] spanned=true long=2024 date=2024 en-US:MMMd=MMM d en-US:hm=h:mm a en-US:Hm=HH:mm en-US:jms=h:mm:ss a en-US:dMMMMyyyy=MMMM d, yyyy de-DE:dMMMMyyyy=d. MMMM yyyy en-GB:yMd=dd/MM/y en-US:EEEEMMMMd=EEEE, MMMM d fr-FR:MMMEd=E d MMM en-US:MMMM d=MMMM d order=Mdy time=h:mm a short=M/d/yy medium=MMM d, y long=MMMM d, y
D/Formats: dateUtils [March 5, 2024] [7:08 PM] [Tue, Mar 5, 2024] [3/5/2024] [19:08] [March 5] [March 2024]
D/Formats: urlQuery a=3#f b=_b_ c=x_y d=null n=4 k=a_b skip=false unescape=a b c%zzA
D/Formats: base64 default=+/8+QQ==| url=-_8-QQ crlf=84 skip=1 decode=true unpadded=4 bad=bad base-64
D/Formats: base64Streams 138=truetrue 134=truetrue 140=truetrue noClose=AQI=,false mark=false bad=Base64DataException:bad base-64
D/Formats: jsonStream out={| "s": "a\"b\u2028</",| "n": 9007199254740993,| "d": 2.5,| "b": true,| "z": null,| "a": [|  1,|  {},|  []| ]|} read={s:"a"b<LS></";n:#9007199254740993;d:#2.5;b:true;z:null;a:[#1;{};[];];} END_DOCUMENT skip=k=v lenient={a:"b";c:"unq";d:[#1;#2;null;null;];},true numbers=12|100|-0.0|3 err=MalformedJsonException:Use JsonReader.setLenient(true) to accept malformed JSON at line 1 column 3 err=MalformedJsonException:Use JsonReader.setLenient(true) to accept malformed JSON at line 1 column 5 err=MalformedJsonException:Unterminated array at line 1 column 5 err=MalformedJsonException:Use JsonReader.setLenient(true) to accept malformed JSON at line 1 column 9 err=EOFException:End of input state=Expected an int but was BEGIN_ARRAY frac=1.5,1.5 top=JSON must start with an array or an object.
D/Formats: attrs count=15 first=http://schemas.android.com/apk/res/android|text=@android:string/ok text=104000a id=7 style=1030005 n=16 neg=-12 oct=15 color=ff0000 big=-1 b=true f=1.5 mode=1 ref=0 theme=9 num=7f010001 missing=42 class=x.Y idAttr=@+id/none_such nameRes=0 byIndex=16 resSame=true enc=UTF_8
D/Formats: compact en-US:SHORT=0|1.5|999|1K|1.2K|12K|123K|1.5M|-2.5K|2B|4.3K en-US:LONG=0|1.5|999|1 thousand|1.2 thousand|12 thousand|123 thousand|1.5 million|-2.5 thousand|2 billion|4.3 thousand de-DE:SHORT=0|1,5|999|1050|1234|12.345|123.456|1,5 Mio.|-2500|2 Mrd.|4321 de-DE:LONG=0|1,5|999|1 Tausend|1,2 Tausend|12 Tausend|123 Tausend|1,5 Millionen|-2,5 Tausend|2 Milliarden|4,3 Tausend ja-JP:SHORT=0|1.5|999|1050|1234|1.2万|12万|150万|-2500|20億|4321 ja-JP:LONG=0|1.5|999|1050|1234|1.2万|12万|150万|-2500|20億|4321 ulocale=99K
D/Formats: numbers de=1.234.567,891 pct=26% pattern=1,234.50,#,##0.00 int=2,4 frac=1234,50 parsed=1234.5 ar=[٠, ١, ٢, ٣, ٤, ٥, ٦, ٧, ٨, ٩],1632 fr=,8239 us=-%
D/Formats: ulocale id=de_DE@collation=phonebook,de_DE,phonebook,zh-Hant-TW likely=en_Latn_US,zh_Hant_TW,Cyrl,Arab rtl=truefalse parts=CNHant tag=pt_BR china=zh_Hans_CN,en_US built=en_GB@calendar=japanese display=Germany
D/Formats: icuDates en-US:yMMMMEEEEd=Tuesday, March 5, 2024 es-ES:yMMMM=Marzo de 2024 de-DE:yMMMd=5. März 2024 ja-JP:yMMMEd=2024年3月5日(火) en-US:jm=7:08 PM de-DE:jm=19:08 fr-FR:MMMMd=5 mars long=March 6, 2024 pattern=2024-03-05 14:08,yyyy-MM-dd HH:mm ny=America/New_York,-18000000,-18000000,true,false unknown=Etc/Unknown context=CAPITALIZATION_NONE,4 parsed=1709665680000 zoned=2024-03-05 14:08 America/New_York,1709665680000,yyyy-MM-dd HH:mm VV
D/Formats: icuCalendar type=gregorian fields=2024,2,5,3,14,2024,2460375,50880000,3 week=1,1,2,4,7 feb=5,29,true,1,true leap=true,false millis=-2208988800000 zone=UTC
D/Formats: icuPatterns en-US=MMM d, y|h:mm a|HOUR_CYCLE_12 de-DE=d. MMM y|HH:mm|HOUR_CYCLE_23 ja-JP=y年M月d日|H:mm|HOUR_CYCLE_23 en-GB=d MMM y|HH:mm|HOUR_CYCLE_23 decimal=,
D/Formats: icuBreaks chars=0,2,6,7 words=0:0,5:200,6:0,7:0,12:200,13:0,15:100, sentences=0,10,18 lines=0,4,8,13 boundary=truefalse preceding=4 following=4
D/Formats: icuNumberFormatter en-US=fahrenheit de-DE=celsius en-US-u-mu-celsius=celsius plain=1,234.5678|-42|0.123457 fixed=1,234.57 sig=1,230 int=1,235 min=5.00 grouping=1234.5 sign=+3|0 de=1.234,5 compact=1.2K|5.6 million units=21.5°C|5 km|5 kilometers|25% usage=68°F decimal=2.2 id=speed measure=5 kilometers|12.346 kilometers per hour|3 km/h|2 hr, 5 min|WIDE
D/Formats: unicodeSet emoji=338,truefalse,truefalse,4,true,frozen pattern=[a-zé{ch}[0-9]-[5]]|[a-z\u00E9{ch}[0-9]-[5]]|37|truetrue flat=[a-cx{xy}] ops=[c-fq],[^a-c],[a-c] props=truefalse[\p{Nd}&[\u0000-\u007F]],3,truefalsetruetruetruetruetrue bad=IllegalArgumentException span=6,7,2,3 case=[ABab],[Kk\u00DF\u1E9E\u212A{ss}],[Aa{BC}{Bc}{bc}],6 ranges=a-c;x;😀; iter=b;c;xy; mutate=[b-df-hjk],100,7,-1truetruetruetrue,true1114112
D/Formats: lists en-US=A, B, and C|x or y|A B C en-GB=A, B and C|x or y|A B C de-DE=A, B und C|x oder y|A, B und C fr-FR=A, B et C|x ou y|A B C ja-JP=A、B、C|xまたはy|ABC zh-TW=A、B和C|x或y|ABC ru-RU=A, B и C|x или y|A B C es=agua, hielo e invierno|siete u ocho short=A, B, & C pattern={0}, {1}, {2}, and {3} one=solo empty=[]
D/Formats: alphabeticIndex en=…ABCDEFGHIJKLMNOPQRSTUVWXYZ…,28 buckets=…U:(x)=6;1st=5;|AN:Åland Islands=1;Albania=0;|CN:Côte d’Ivoire=2;|UN:united states=4;|ZN:Zimbabwe=3;|…O:Ελλάδα=7;Россия=8;日本=9;| records=10 immutable=28,P,UNDERFLOW,true,0 max=<AEIMQUY>,0,6,… ru=…АБВГДЕЖЗИЙКЛМНОПРСТУФХЦЧШЩЫЭЮЯ… Россия>Р;Ёлка>Е;Йемен>Й;Latvia>…;42>…; ja=…あかさたなはまやらわ… にほん>な;カナダ>か;わかやま>わ;America>…;日本>…; ja+en=…ABCDEFGHIJKLMNOPQRSTUVWXYZ…あかさたなはまやらわ… zh=28 中国>Z;美国>M;阿富汗>A;Brazil>B;日本>R;
D/Formats: symbols plus=++,2 pad=* sig=@ exp=×· spacing=[[:^S:]&[:^Z:]]|[:digit:]|160 set=::.'\'''\''+++8722pct%,falsetrue
D/Formats: textSpans annotation=key=value,18 bidi=abc|<200e><202b><05d0><05d1><202c><200e>|<200f><202a>abc<202c><200f>|truefalsetruetrue scaleX=2.0,2.0 locale=ja_JP,fr-FR,de,fr_FR tts=android.type.verbatim:abc|android.type.cardinal:42|5meter|9:5|android.type.text:x singleLine=a b<feff>c,5
D/Formats: textClassifier noOp=true,TextClassifier.NO_OP classify=0,null,0 select=5-8,null links=0 session=falsetrue,IllegalStateException custom=true apply=023,1,url6-11 entities=address,0.5,0.0 config=[a, c] range=IllegalArgumentException
D/Formats: regex svg=<a fill="none"/><b fill="p:50"/><c fill="#fff"/> split=[p, 50][nv, 40][none] groups=1,0 group1=IndexOutOfBoundsException ref=IndexOutOfBoundsException replace=f[o$][o$],f$0o'
if [ "$got" != "$want" ]; then
    echo "FAIL: formats log differs" >&2
    printf '%s\n' "$want" > "$root/want.txt"
    printf '%s\n' "$got" > "$root/got.txt"
    diff -u "$root/want.txt" "$root/got.txt" >&2 || true
    echo "full log:" >&2
    echo "$log" >&2
    exit 1
fi
echo "ok: formats ($(echo "$got" | wc -l) lines)"
