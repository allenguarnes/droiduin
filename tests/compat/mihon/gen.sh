#!/bin/sh
# Regenerates the covers tests/compat/mihon.sh serves from its local server (ImageMagick):
# one solid colour per format, so a screenshot pixel tells which one drew, plus the store's
# extension icon.
set -eu
cd "$(dirname "$0")"
magick -size 90x135 xc:'#d03030' -strip cover.png
magick -size 90x135 xc:'#30a040' -strip -quality 95 cover.jpg
magick -size 90x135 xc:'#3050d0' -strip -define webp:lossless=false -quality 90 cover.webp
magick -size 48x48 xc:'#c040c0' -strip icon.png
