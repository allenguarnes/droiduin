#!/bin/sh
# Builds build/tls.apk with SDK build-tools only (no Gradle): the TLS probe of
# tests/framework/tls.sh. OkHttp (Apache-2.0) comes from Maven Central, checked against the
# digests below and kept in target/tls-jars; each version is dexed with its Runner (okhttp/
# for 3 to 5, one source for all of them; okhttp2/ for OkHttp 2) into an asset jar of its
# own, its dependencies into another (okio 1 for OkHttp 2 and 3; okio 3 and the Kotlin
# standard library for 4 and 5), and assets/okhttp.txt lists them for the app. Exits 2 when a jar can't be fetched (offline).
# Unsigned.
set -eu
cd "$(dirname "$0")"
. ../once.sh
sdk=${ANDROID_HOME:-$HOME/Android/Sdk}
bt=$sdk/build-tools/${BUILD_TOOLS:-36.0.0}
jar=$sdk/platforms/${PLATFORM:-android-37.0}/android.jar
out=build
jars=../../../target/tls-jars
maven=https://repo1.maven.org/maven2

# fetch <path under Maven Central> <sha256>: the file in $jars, fetched once.
fetch() {
    file=$jars/${1##*/}
    if ! echo "$2  $file" | sha256sum -c --status 2> /dev/null; then
        mkdir -p "$jars"
        curl -sfL -o "$file.part" "$maven/$1" || {
            echo "cannot fetch $maven/$1" >&2
            exit 2
        }
        echo "$2  $file.part" | sha256sum -c --status || {
            echo "digest mismatch: $maven/$1" >&2
            exit 1
        }
        mv "$file.part" "$file"
    fi
}
fetch com/squareup/okio/okio/1.17.6/okio-1.17.6.jar \
    8e88b055523cc80613dfb844d598740e10ada62f4bd98304cdd140c5854cc3b6
fetch com/squareup/okio/okio-jvm/3.16.4/okio-jvm-3.16.4.jar \
    2196b993cd34dbbd919e7e01f57a4781b58bee80f86106163e287c20343a96a7
fetch org/jetbrains/kotlin/kotlin-stdlib/2.2.21/kotlin-stdlib-2.2.21.jar \
    6558a3d233da56a20934b32159f9db5f86ed5816ef098f78a2c223dc6abb79dd
fetch com/squareup/okhttp/okhttp/2.7.5/okhttp-2.7.5.jar \
    88ac9fd1bb51f82bcc664cc1eb9c225c90dc4389d660231b4cc737bebfe7d0aa
fetch com/squareup/okhttp3/okhttp/3.12.0/okhttp-3.12.0.jar \
    71787f2c599e0441c7a4413983bfdd93d40b56e1badc5e0413d6a4c485ba3f35
fetch com/squareup/okhttp3/okhttp/3.12.13/okhttp-3.12.13.jar \
    508234e024ef7e270ab1a6d5b356f5b98e786511239ca986d684fd1e2cf7bc82
fetch com/squareup/okhttp3/okhttp/3.14.9/okhttp-3.14.9.jar \
    2570fab55515cbf881d7a4ceef49fc515490bc027057e666776a2832465aeca0
fetch com/squareup/okhttp3/okhttp/4.2.2/okhttp-4.2.2.jar \
    5064182cff40b100ce57fbf3ce985e12e38cf4433724e81b175c1843eaecbb75
fetch com/squareup/okhttp3/okhttp/4.12.0/okhttp-4.12.0.jar \
    b1050081b14bb7a3a7e55a4d3ef01b5dcfabc453b4573a4fc019767191d5f4e0
# OkHttp 5's Android variant (the one Gradle gives Android apps): its classes.jar.
fetch com/squareup/okhttp3/okhttp-android/5.3.2/okhttp-android-5.3.2.aar \
    f1a78812ebeef4d45eee0dbeb4f27347210f564d2b8ee411f012ce8573b0a658

rm -rf "$out" && mkdir -p "$out/gen" "$out/classes" "$out/runner" "$out/runner2" "$out/assets" \
    "$out/dex"
unzip -q -o -d "$out/okhttp-android-5.3.2" "$jars/okhttp-android-5.3.2.aar" classes.jar
cp "$out/okhttp-android-5.3.2/classes.jar" "$out/okhttp-5.3.2.jar"
javac --release 8 -Xlint:-options -cp "$jars/okhttp-3.12.13.jar" -d "$out/runner" \
    okhttp/com/example/tls/okhttp/Runner.java
javac --release 8 -Xlint:-options -cp "$jars/okhttp-2.7.5.jar" -d "$out/runner2" \
    okhttp2/com/example/tls/okhttp/Runner.java

# dexjar <asset name> <class or jar>...: one dex jar in the APK's assets.
dexjar() {
    name=$1
    shift
    rm -rf "$out/dex" && mkdir -p "$out/dex"
    "$bt/d8" --lib "$jar" --min-api 24 --output "$out/dex" "$@" 2> "$out/d8-$name.log" ||
        { cat "$out/d8-$name.log" >&2; exit 1; }
    (cd "$out/dex" && zip -q "../assets/$name" classes*.dex)
}
dexjar okio1.jar "$jars/okio-1.17.6.jar"
dexjar kotlin.jar "$jars/okio-jvm-3.16.4.jar" "$jars/kotlin-stdlib-2.2.21.jar"
: > "$out/assets/okhttp.txt"
for v in 2.7.5 3.12.0 3.12.13 3.14.9 4.2.2 4.12.0 5.3.2; do
    case $v in
        2.* | 3.*) deps=okio1.jar ;;
        *) deps=kotlin.jar ;;
    esac
    case $v in
        2.*) runner=$(find "$out/runner2" -name '*.class') ;;
        *) runner=$(find "$out/runner" -name '*.class') ;;
    esac
    case $v in
        5.*) lib=$out/okhttp-$v.jar ;;
        *) lib=$jars/okhttp-$v.jar ;;
    esac
    dexjar "okhttp-$v.jar" $runner "$lib"
    echo "okhttp-$v $deps okhttp-$v.jar" >> "$out/assets/okhttp.txt"
done

"$bt/aapt2" link -I "$jar" --manifest AndroidManifest.xml --java "$out/gen" \
    --min-sdk-version 24 --target-sdk-version 35 --version-code 1 --version-name 1.0 \
    -A "$out/assets" -o "$out/tls.apk"
javac --release 8 -Xlint:-options -cp "$jar" -d "$out/classes" $(find src "$out/gen" -name '*.java')
"$bt/d8" --lib "$jar" --min-api 24 --output "$out" $(find "$out/classes" -name '*.class')
(cd "$out" && zip -q tls.apk classes.dex)
echo "built $PWD/$out/tls.apk"
