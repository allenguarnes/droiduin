#!/bin/sh
# Builds build/packages.apk and build/ext.apk with SDK build-tools only (no Gradle): the app
# of tests/framework/packages.sh and its plugin (ext/: no launcher activity, a feature and
# meta-data naming its class, as a manga reader's extension has; a shared library and a host
# class it lacks, as microG has), which the app carries
# as assets/ext.apk. Also build/source.apk (source/), a Mihon source extension for
# tests/compat/mihon.sh, compiled against stand-ins of the Mihon and Kotlin types it uses
# (source/stubs/, left out of the APK: Mihon's class loader has the real ones). The plugin
# and the source are signed (v1, v2, v3) with a test key generated once under
# target/test-keys/; the app is unsigned (build/packages-signed-1.apk and -2.apk, versions 1
# and 2 signed with the test key, are for the self-update; assets/ext-other.apk is the plugin
# signed with a second key). And the split app (split/, see below) with ABI
# splits for bundles.
set -eu
cd "$(dirname "$0")"
. ../once.sh
sdk=${ANDROID_HOME:-$HOME/Android/Sdk}
bt=$sdk/build-tools/${BUILD_TOOLS:-36.0.0}
jar=$sdk/platforms/${PLATFORM:-android-37.0}/android.jar
out=build

http=$sdk/platforms/${PLATFORM:-android-37.0}/optional/org.apache.http.legacy.jar
rm -rf "$out" && mkdir -p "$out/ext/classes" "$out/ext/stubs" "$out/classes" "$out/assets"
"$bt/aapt2" compile --dir ext/res -o "$out/ext/res.zip"
"$bt/aapt2" link -I "$jar" --manifest ext/AndroidManifest.xml \
    --min-sdk-version 24 --target-sdk-version 35 --version-code 3 --version-name 1.4.3 \
    -o "$out/ext/ext.apk" "$out/ext/res.zip"
# Its host class (ext/stubs) is left out of the APK.
javac --release 8 -Xlint:-options -cp "$jar" -d "$out/ext/stubs" $(find ext/stubs -name '*.java')
javac --release 8 -Xlint:-options -cp "$jar:$http:$out/ext/stubs" -d "$out/ext/classes" \
    $(find ext/src -name '*.java')
"$bt/d8" --lib "$jar" --lib "$http" --lib "$out/ext/stubs" --min-api 24 --output "$out/ext" \
    $(find "$out/ext/classes" -name '*.class')
(cd "$out/ext" && zip -q ext.apk classes.dex)
keys=../../../target/test-keys
if [ ! -f "$keys/packages-ext.p12" ]; then
    mkdir -p "$keys"
    keytool -genkeypair -keystore "$keys/packages-ext.p12.tmp" -storetype PKCS12 \
        -storepass droiduin -alias ext -keyalg RSA -keysize 2048 -validity 10000 \
        -dname 'CN=Droiduin Packages Test' > /dev/null 2>&1
    mv "$keys/packages-ext.p12.tmp" "$keys/packages-ext.p12"
fi
"$bt/apksigner" sign --ks "$keys/packages-ext.p12" --ks-pass pass:droiduin \
    --v4-signing-enabled false --out "$out/ext.apk" "$out/ext/ext.apk"
cp "$out/ext.apk" "$out/assets/ext.apk"
# The plugin signed by someone else (a second test key), which may not replace it.
if [ ! -f "$keys/packages-other.p12" ]; then
    keytool -genkeypair -keystore "$keys/packages-other.p12.tmp" -storetype PKCS12 \
        -storepass droiduin -alias other -keyalg RSA -keysize 2048 -validity 10000 \
        -dname 'CN=Droiduin Packages Test Other' > /dev/null 2>&1
    mv "$keys/packages-other.p12.tmp" "$keys/packages-other.p12"
fi
"$bt/apksigner" sign --ks "$keys/packages-other.p12" --ks-pass pass:droiduin \
    --v4-signing-enabled false --out "$out/assets/ext-other.apk" "$out/ext/ext.apk"

mkdir -p "$out/source/classes" "$out/source/stubs"
"$bt/aapt2" compile --dir source/res -o "$out/source/res.zip"
"$bt/aapt2" link -I "$jar" --manifest source/AndroidManifest.xml \
    --min-sdk-version 24 --target-sdk-version 35 --version-code 1 --version-name 1.4.1 \
    -o "$out/source/source.apk" "$out/source/res.zip"
javac --release 8 -Xlint:-options -cp "$jar" -d "$out/source/stubs" $(find source/stubs -name '*.java')
javac --release 8 -Xlint:-options -cp "$jar:$out/source/stubs" -d "$out/source/classes" \
    $(find source/src -name '*.java')
"$bt/d8" --lib "$jar" --lib "$out/source/stubs" --min-api 24 --output "$out/source" \
    $(find "$out/source/classes" -name '*.class')
(cd "$out/source" && zip -q source.apk classes.dex)
"$bt/apksigner" sign --ks "$keys/packages-ext.p12" --ks-pass pass:droiduin \
    --v4-signing-enabled false --out "$out/source.apk" "$out/source/source.apk"

# The split app: base.apk with split_config.xxhdpi.apk and split_config.de.apk (aapt2
# --split: resources only those configurations have) and split_feature.apk (a feature split
# of code that uses the base's, which declares the app's launcher activity), all signed with the test key; the app carries them as
# assets/split/. Also, for the refused cases: an unsigned German split, and a feature split of
# another version code.
s=$out/split
mkdir -p "$s/gen" "$s/classes" "$s/feature/classes" "$out/assets/split"
"$bt/aapt2" compile --dir split/res -o "$s/res.zip"
"$bt/aapt2" link -I "$jar" --manifest split/AndroidManifest.xml \
    --min-sdk-version 24 --target-sdk-version 35 --version-code 2 --version-name 2.0 \
    --java "$s/gen" -o "$s/base.apk" --split "$s/split_config.xxhdpi.apk:xxhdpi" \
    --split "$s/split_config.de.apk:de" "$s/res.zip"
javac --release 8 -Xlint:-options -cp "$jar" -d "$s/classes" \
    $(find split/src "$s/gen" -name '*.java')
"$bt/d8" --lib "$jar" --min-api 24 --output "$s" $(find "$s/classes" -name '*.class')
(cd "$s" && zip -q base.apk classes.dex)
for code in 2 3; do
    "$bt/aapt2" link -I "$jar" --manifest split/feature/AndroidManifest.xml \
        --min-sdk-version 24 --version-code $code -o "$s/feature/feature-$code.apk"
done
javac --release 8 -Xlint:-options -cp "$jar:$s/classes" -d "$s/feature/classes" \
    $(find split/feature/src -name '*.java')
"$bt/d8" --lib "$jar" --classpath "$s/classes" --min-api 24 --output "$s/feature" \
    $(find "$s/feature/classes" -name '*.class')
(cd "$s/feature" && zip -q feature-2.apk classes.dex && zip -q feature-3.apk classes.dex)
cp "$s/feature/feature-2.apk" "$s/split_feature.apk"
for apk in base split_config.xxhdpi split_config.de split_feature; do
    "$bt/apksigner" sign --ks "$keys/packages-ext.p12" --ks-pass pass:droiduin \
        --v4-signing-enabled false --out "$out/assets/split/$apk.apk" "$s/$apk.apk"
done
cp "$s/split_config.de.apk" "$out/split-unsigned-de.apk"
"$bt/apksigner" sign --ks "$keys/packages-ext.p12" --ks-pass pass:droiduin \
    --v4-signing-enabled false --out "$out/split-feature-v3.apk" "$s/feature/feature-3.apk"
# ABI splits of the split app for the bundle tests (build/abi/): x86_64 and arm64-v8a, each
# with a stand-in lib/<abi>/libbundle.so (never loaded), signed like the others; and an
# arm64-v8a one with libextra.so too (build/abi-extra/), which makes x86_64 incomplete. The
# app carries them as assets/abi/ and assets/abi-extra/, for sessions the install refuses.
for abi in x86_64 arm64-v8a arm64-v8a-extra; do
    name=config.$(echo ${abi%-extra} | tr - _)
    dir=$s/$abi
    rm -rf "$dir" && mkdir -p "$dir/lib/${abi%-extra}" "$out/abi" "$out/abi-extra"
    printf '<manifest xmlns:android="http://schemas.android.com/apk/res/android"\n    package="com.example.packages.split" split="%s">\n    <application android:hasCode="false" />\n</manifest>\n' \
        "$name" > "$dir/AndroidManifest.xml"
    "$bt/aapt2" link -I "$jar" --manifest "$dir/AndroidManifest.xml" \
        --min-sdk-version 24 --version-code 2 -o "$dir.apk"
    printf 'not an ELF' > "$dir/lib/${abi%-extra}/libbundle.so"
    [ "$abi" = "${abi%-extra}" ] || printf 'not an ELF' > "$dir/lib/${abi%-extra}/libextra.so"
    (cd "$dir" && zip -qr ../$abi.apk lib)
    case $abi in *-extra) to=$out/abi-extra ;; *) to=$out/abi ;; esac
    "$bt/apksigner" sign --ks "$keys/packages-ext.p12" --ks-pass pass:droiduin \
        --v4-signing-enabled false --out "$to/split_$name.apk" "$dir.apk"
done
mkdir -p "$out/assets/abi" "$out/assets/abi-extra"
cp "$out/abi/split_config.arm64_v8a.apk" "$out/abi/split_config.x86_64.apk" "$out/assets/abi/"
cp "$out/abi-extra/split_config.arm64_v8a.apk" "$out/assets/abi-extra/"
# A feature split whose code loads a library no APK has (split/native/), for the check that
# reads the code when there is no ARM split to compare with.
mkdir -p "$s/native/classes"
"$bt/aapt2" link -I "$jar" --manifest split/native/AndroidManifest.xml \
    --min-sdk-version 24 --version-code 2 -o "$s/native/native.apk"
javac --release 8 -Xlint:-options -cp "$jar" -d "$s/native/classes" \
    $(find split/native/src -name '*.java')
"$bt/d8" --lib "$jar" --min-api 24 --output "$s/native" $(find "$s/native/classes" -name '*.class')
(cd "$s/native" && zip -q native.apk classes.dex)
"$bt/apksigner" sign --ks "$keys/packages-ext.p12" --ks-pass pass:droiduin \
    --v4-signing-enabled false --out "$out/split-native.apk" "$s/native/native.apk"

# The isolated split app (isolated/): base.apk (android:isolatedSplits) with feature splits
# split_a.apk and split_b.apk, which uses a and declares the launcher activity; each split's
# code compiled against the code it may use. Signed with the test key, in build/isolated/.
i=$out/isolated
mkdir -p "$i/classes" "$i/a/classes" "$i/b/classes"
"$bt/aapt2" link -I "$jar" --manifest isolated/AndroidManifest.xml \
    --min-sdk-version 26 --target-sdk-version 35 --version-code 1 --version-name 1.0 \
    -o "$i/base.apk"
javac --release 8 -Xlint:-options -cp "$jar" -d "$i/classes" $(find isolated/src -name '*.java')
"$bt/d8" --lib "$jar" --min-api 26 --output "$i" $(find "$i/classes" -name '*.class')
(cd "$i" && zip -q base.apk classes.dex)
cp=$i/classes
d8cp="--classpath $i/classes"
for split in a b; do
    "$bt/aapt2" link -I "$jar" --manifest isolated/$split/AndroidManifest.xml \
        --min-sdk-version 26 --version-code 1 -o "$i/$split/split.apk"
    javac --release 8 -Xlint:-options -cp "$jar:$cp" -d "$i/$split/classes" \
        $(find isolated/$split/src -name '*.java')
    "$bt/d8" --lib "$jar" $d8cp --min-api 26 --output "$i/$split" \
        $(find "$i/$split/classes" -name '*.class')
    (cd "$i/$split" && zip -q split.apk classes.dex)
    cp=$cp:$i/$split/classes
    d8cp="$d8cp --classpath $i/$split/classes"
done
for apk in base a/split b/split; do
    case $apk in base) name=base ;; *) name=split_${apk%/split} ;; esac
    "$bt/apksigner" sign --ks "$keys/packages-ext.p12" --ks-pass pass:droiduin \
        --v4-signing-enabled false --out "$i/$name.apk" "$i/$apk.apk"
done

"$bt/aapt2" link -I "$jar" --manifest AndroidManifest.xml \
    --min-sdk-version 24 --target-sdk-version 35 --version-code 1 --version-name 1.0 \
    -A "$out/assets" -0 apk -o "$out/packages.apk"
javac --release 8 -Xlint:-options -cp "$jar" -d "$out/classes" $(find src -name '*.java')
"$bt/d8" --lib "$jar" --min-api 24 --output "$out" $(find "$out/classes" -name '*.class')
(cd "$out" && zip -q packages.apk classes.dex)
# The app signed with the test key, version 1 and 2, for the self-update.
"$bt/aapt2" link -I "$jar" --manifest AndroidManifest.xml \
    --min-sdk-version 24 --target-sdk-version 35 --version-code 2 --version-name 2.0 \
    -A "$out/assets" -0 apk -o "$out/packages-2.apk"
(cd "$out" && zip -q packages-2.apk classes.dex)
for v in 1 2; do
    case $v in 1) from=packages.apk ;; *) from=packages-2.apk ;; esac
    "$bt/apksigner" sign --ks "$keys/packages-ext.p12" --ks-pass pass:droiduin \
        --v4-signing-enabled false --out "$out/packages-signed-$v.apk" "$out/$from"
done
echo "built $PWD/$out/packages.apk, $PWD/$out/ext.apk and $PWD/$out/source.apk"
