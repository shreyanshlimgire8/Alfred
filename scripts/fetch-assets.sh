#!/usr/bin/env bash
# Fonts (SIL Open Font License, from google/fonts) are fetched and checked at build time.
# If branding/logo.png or logo.jpg exists in the repository, it replaces the drawn app icon.
set -e
cd "$(dirname "$0")/.."
FONTS=android/app/src/main/res/font
mkdir -p "$FONTS"
BASE=https://raw.githubusercontent.com/google/fonts/d50d12f162efc7bde4ce60f64b03949c56c9f317/ofl
get() {
  [ -f "$FONTS/$1" ] || curl -fsSL -o "$FONTS/$1" "$BASE/$2"
  echo "$3  $FONTS/$1" | sha256sum -c - >/dev/null
}
get figtree.ttf 'figtree/Figtree%5Bwght%5D.ttf' 26ad3db9b31ff7dde67a91ff515d022d2f495cd506590699cf264f0bfe6fb714
get newsreader.ttf 'newsreader/Newsreader%5Bopsz,wght%5D.ttf' 8a08d13f8a6c0d51be379a60af84f945f65369a67e509ee3c3bdcc421254d7c1

LOGO=$(ls branding/logo.png branding/logo.jpg branding/logo.jpeg 2>/dev/null | head -1)
if [ -n "$LOGO" ]; then
  python3 -c "import PIL" 2>/dev/null || pip install --quiet pillow
  python3 - "$LOGO" <<'PY'
import os
import sys
from PIL import Image
# The launcher shows the middle two thirds of an adaptive icon, so the picture is centred on black.
art = Image.open(sys.argv[1]).convert("RGB")
side = max(art.size)
square = Image.new("RGB", (side, side), "black")
square.paste(art, ((side - art.width) // 2, (side - art.height) // 2))
canvas = Image.new("RGB", (432, 432), "black")
canvas.paste(square.resize((336, 336), Image.LANCZOS), (48, 48))
os.makedirs("android/app/src/main/res/drawable-nodpi", exist_ok=True)
canvas.save("android/app/src/main/res/drawable-nodpi/ic_alfred_photo.png")
xml = "android/app/src/main/res/mipmap-anydpi-v26/ic_launcher.xml"
text = open(xml).read().replace("@drawable/ic_alfred_fg", "@drawable/ic_alfred_photo")
open(xml, "w").write(text)
PY
fi
