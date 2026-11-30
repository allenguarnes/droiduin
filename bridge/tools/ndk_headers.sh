# NDK API headers the proxy libraries (glibc_host/proxy_ndk) compile against, at their AOSP paths
# in the source root (sourced by build.sh, which defines W, SRC and AOSP_TAG). Whole include
# directories, fetched as gitiles tree archives; those archives are not byte-stable, so the
# extracted contents are pinned instead.
ndk_headers() { # project path content-sha256
  d=$W/dl/aosp-tree/$1/$2
  if [ ! -d "$d" ]; then  # extract beside it and rename, so an interrupted fetch is never used
    rm -rf "$d.tmp"; mkdir -p "$d.tmp"
    curl -fsSL --retry 6 --retry-delay 3 --retry-all-errors \
      "https://android.googlesource.com/$1/+archive/refs/tags/$AOSP_TAG/$2.tar.gz" | tar -xz -C "$d.tmp"
    mv "$d.tmp" "$d"
  fi
  h=$(cd "$d" && find . -type f | LC_ALL=C sort | xargs sha256sum | sha256sum | cut -d' ' -f1)
  [ "$h" = "$3" ] || { echo "ndk_headers: content hash mismatch for $1/$2: $h" >&2; exit 1; }
  p=$(echo "$1" | sed 's,^platform/,,')
  mkdir -p "$SRC/$p/$2"; cp -r "$d/." "$SRC/$p/$2/"
}
ndk_headers platform/frameworks/native include/android 63b2b75908453f798f141152ab2feeb3088eb98c0e3c5c9f64f604d3a569fde5
ndk_headers platform/frameworks/native libs/nativewindow/include 8b14d70b4b338d17ccebe3e96814b434816031cd3597597b3f335d5a0f0eb159
ndk_headers platform/frameworks/native libs/arect/include 7f04db46d32671a02b6b7e90aecda861f35a6853349b8224013de73d8a348abc
ndk_headers platform/frameworks/native opengl/include 3e0e678f3d63f2530e153d4c8bf3d259e9280c4e992321be409a863d2531034f
ndk_headers platform/frameworks/native vulkan/include 281437fe444dee3d8b9fe889e9882d435c6e1c1fcc85b5ad38f137c830f1ee48
ndk_headers platform/external/vulkan-headers include 1573b7cba1e623aa95508b5a1c6063fb430876c6ade4228192b533575c03cc06
ndk_headers platform/frameworks/av media/ndk/include 67e543531524b0f881e7f79d40ff322dfa17195a44094c1e6efbc745911eb829
ndk_headers platform/frameworks/av camera/ndk/include 129ad076ab7f7f9f4d90f9b83ed7d1e247f2afdf313c59a90adeb9851873f655
ndk_headers platform/frameworks/av media/libaaudio/include a8c5106c2632e838da4ab49837422c26cdeb9e0fe73c1a034f42d59d22519f35
ndk_headers platform/frameworks/wilhelm include 23a78eaf595b2a555b6da7a0207665f2ed708bb1adb7c48036db2a2dbbbc5503
