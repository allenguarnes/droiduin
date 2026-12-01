# The Vulkan proxy's generated header (sourced by build.sh, which defines W, SRC, fetch and
# aosp_file). Berberis describes every Vulkan type and function to its trampolines in
# vulkan_xml-inl.h, which its Go generator (native_bridge_support/android_api/libvulkan/proxy,
# gen_vulkan) writes from the Vulkan registry, vk.xml; Soong runs it as a genrule. Here a pinned
# Go toolchain (go.dev, unpacked under $W/dl) builds the generator, which writes the header next
# to vulkan_xml.h, where that header includes it from (about 20 MB, so generated, never stored).
GO_VERSION=1.27.4
GO_SHA256=7226736c2339719cda28fbf3a54d71aa63bcefe376e98cef00034268dab24840
fetch "$W/dl/go$GO_VERSION.linux-amd64.tar.gz" $GO_SHA256 https://go.dev/dl/go$GO_VERSION.linux-amd64.tar.gz
[ -x "$W/dl/go$GO_VERSION/bin/go" ] || { rm -rf "$W/dl/go$GO_VERSION" "$W/dl/go$GO_VERSION.tmp"
  mkdir -p "$W/dl/go$GO_VERSION.tmp"; tar -xzf "$W/dl/go$GO_VERSION.linux-amd64.tar.gz" -C "$W/dl/go$GO_VERSION.tmp" --strip-components=1
  mv "$W/dl/go$GO_VERSION.tmp" "$W/dl/go$GO_VERSION"; }
# the registry the NDK's vulkan headers (tools/ndk_headers.sh) were made from
aosp_file platform/external/vulkan-headers registry/vk.xml external/vulkan-headers/registry/vk.xml 8b739be4639e84de793b92325072a1e0c5db57d8f007f2989d9183d86070e58a
# vk_android_native_buffer.h (the NDK vulkan headers' Android part) includes it
aosp_file platform/system/core libcutils/include/cutils/native_handle.h system/core/libcutils/include/cutils/native_handle.h af0277ffd3756c4c1047071742c362ef1b3f036552eefad98980266fc4660e9c
VKP=$SRC/frameworks/libs/native_bridge_support/android_api/libvulkan/proxy
GOP=$W/out/go/path   # a GOPATH laid out as the Go packages' Android.bp pkgPath names them
rm -rf "$GOP"; mkdir -p "$GOP/src/berberis/cpp_types" "$GOP/src/berberis/vulkan_types" "$GOP/src/berberis/vulkan_xml" "$GOP/src/gen_vulkan"
cp "$VKP/cpp_types.go" "$GOP/src/berberis/cpp_types/"
cp "$VKP/vulkan_types.go" "$GOP/src/berberis/vulkan_types/"
cp "$VKP/vulkan_xml.go" "$GOP/src/berberis/vulkan_xml/"
cp "$VKP/gen_vulkan.go" "$GOP/src/gen_vulkan/"
(cd "$GOP" && GOPATH="$GOP" GO111MODULE=off GOTOOLCHAIN=local GOFLAGS= GOCACHE="$W/out/go/cache" \
  "$W/dl/go$GO_VERSION/bin/go" build -o "$W/out/go/gen_vulkan" gen_vulkan)
"$W/out/go/gen_vulkan" --xml "$VKP/vulkan_xml-inl.h" --input "$SRC/external/vulkan-headers/registry/vk.xml" \
  --guest_arch arm64 --host_arch x86_64
