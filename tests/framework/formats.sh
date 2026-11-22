#!/bin/sh
# End-to-end data format test: builds the formats test APK, runs it with `droiduin run` in a
# fresh prefix, and checks its log: SAX through org.xmlpull.v1.sax2.Driver (prefix mappings,
# entities, CDATA), XmlPullParser edge cases (tokens, namespaces, DOCTYPE entities, positions,
# encodings, errors, relaxed mode), org.json round trips and errors, XmlSerializer output (namespaces,
# escaping, indent) and Xml.parse, Formatter file sizes and IP addresses, DateFormat (Android
# patterns, skeletons, locale formats), DateUtils.formatDateTime flags, UrlQuerySanitizer
# (parameters, sanitizers, unescape), Base64 (flags, lenient decode), Xml.asAttributeSet over a
# plain pull parser (number forms, references, lists) and over a resource parser.
# Add checks here for: parsers, serializers and text formatters that need no resources
# (json, xml, html, number/date/size formatting).
set -eu
cd "$(dirname "$0")/../.."
# Settings from the store only, never from the desktop running the test.
export DROIDUIN_HOST=none
[ -f target/framework/framework.jar ] || sh framework/build.sh
[ -f target/framework/framework-res.apk ] || sh framework/res/build.sh > /dev/null
sh tests/apks/formats/build.sh > /dev/null
cargo build -q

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
want='D/Formats: sax pm(p=urn:p) <|root> <urn:p|p:item n=1> [a&<b>] </p:item> <|item> </item> </root> /pm(p) end
D/Formats: pull tokens=IGN[|]DOC[ r [<!ENTITY e "E">]]IGN[|]STA(r)4@4:6COM[c]PRO[pi d]TEX[t]ENT(e)CDS[<c>]ENT(lt)STA(p:i)END(p:i)STA(j)END(j)STA(k)TEX[ s ]END(k)END(r) ver=1.0 next=<urn:d|null:r d1 ns2 urn:p|a=1A |b=x y\tz>[tE<c><]<urn:p|p:i d2 ns2 empty></i><urn:d|null:j d2 ns2></j><urn:d|null:k d2 ns2>nextText[ s ]</r> a=1A,x y\tz enc=UTF-16LE:é中,ISO-8859-1:é,UTF-8:é err=1:11,1:7,1:6,1:10,1:9 relaxed=v:&x; &
D/Formats: json a=1 b=4,true,true,2.5,true long=9007199254740993 str={"a":1,"b":[true,null,2.5,"x\"y(e)"],"c":{"d":9007199254740993},"e":1,"f":"<\/t>\n","g":9223372036854775807,"h":0.1} indent={|  "k": [|    1,|    {}|  ]|} opt=-1,1,null,1.0 err=No value for missing err2=Value </t>| at f of type java.lang.String cannot be converted to int err3=Expected `:` after bad at character 4 of {bad stringer={"n":3,"l":[false]}
D/Formats: xml doc=<?xml version=`1.0` encoding=`utf-8` standalone=`yes` ?>|<map a:k=`v"&lt;&amp;&#9;` xmlns:a="urn:a">|  <string name="x">a&lt;b&amp;c&gt;(e)</string>|  <n0:e n0:q="1" xmlns:n0="urn:b" /><!-- hi --><![CDATA[x]]]]><![CDATA[>y]]>|</map> writer=<t>&#233;&#128512;</t> parse=<a1<b0[t] end
D/Formats: formatter 0 B/0 B 899 B/899 B 0.90 kB/0.90 kB 1.50 kB/1.5 kB 10.50 MB/11 MB 123 MB/123 MB -2.05 kB/-2.0 kB ip=192.168.0.1 null=true
D/Formats: dateFormat [2024-03-05 19:08:09] [Tuesday, March 5, 24 7:08 PM at +0000 UTC] [Tue Tue Mar M 3 7 PM] spanned=true long=2024 date=2024 en-US:MMMd=MMM d en-US:hm=h:mm a en-US:Hm=HH:mm en-US:jms=h:mm:ss a en-US:dMMMMyyyy=MMMM d, yyyy de-DE:dMMMMyyyy=d. MMMM yyyy en-GB:yMd=dd/MM/y en-US:EEEEMMMMd=EEEE, MMMM d fr-FR:MMMEd=E d MMM order=Mdy time=h:mm a short=M/d/yy medium=MMM d, y long=MMMM d, y
D/Formats: dateUtils [March 5, 2024] [7:08 PM] [Tue, Mar 5, 2024] [3/5/2024] [19:08] [March 5] [March 2024]
D/Formats: urlQuery a=3#f b=_b_ c=x_y d=null n=4 k=a_b skip=false unescape=a b c%zzA
D/Formats: base64 default=+/8+QQ==| url=-_8-QQ crlf=84 skip=1 decode=true unpadded=4 bad=bad base-64
D/Formats: attrs count=15 first=http://schemas.android.com/apk/res/android|text=@android:string/ok text=104000a id=7 style=1030005 n=16 neg=-12 oct=15 color=ff0000 big=-1 b=true f=1.5 mode=1 ref=0 theme=9 num=7f010001 missing=42 class=x.Y idAttr=@+id/none_such nameRes=0 byIndex=16 resSame=true enc=UTF_8'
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
