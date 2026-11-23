#!/bin/sh
# Regenerates the covers tests/compat/mihon.sh serves from its local server (ImageMagick):
# one solid colour per format, so a screenshot pixel tells which one drew, plus the store's
# extension icon. Then the test chapter's pages.
set -eu
cd "$(dirname "$0")"
magick -size 90x135 xc:'#d03030' -strip cover.png
magick -size 90x135 xc:'#30a040' -strip -quality 95 cover.jpg
magick -size 90x135 xc:'#3050d0' -strip -define webp:lossless=false -quality 90 cover.webp
magick -size 48x48 xc:'#c040c0' -strip icon.png
# The test chapter's pages: two colours each (top and bottom halves), so a screenshot pixel
# tells which page shows and that it is upright; one JPEG (most sources' format), one PNG.
# The PNG is several times the test screen's size, so the reader scales it down.
magick -size 360x270 xc:'#e08020' -size 360x270 xc:'#2080e0' -append -strip -quality 95 page1.jpg
magick -size 1600x1200 xc:'#20a070' -size 1600x1200 xc:'#a02060' -append -strip page2.png
