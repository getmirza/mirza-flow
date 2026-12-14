# Status icons without ImageMagick. Usage: uv run --with pillow python -I generate_status_icon.py <text> <name> <pack res folder> <bold ttf>
import sys
from PIL import Image, ImageDraw, ImageFont
text, label, root, font = sys.argv[1:5]
for n, s, pt in [("xxxhdpi",96,80),("xxhdpi",72,62),("xhdpi",48,40),("hdpi",36,32),("mdpi",24,22)]:
    im = Image.new("LA", (s, s), (0, 0))
    d = ImageDraw.Draw(im)
    f = ImageFont.truetype(font, int(pt * 0.75 * 0.9))
    d.text((s/2, s/2), text, font=f, fill=(255, 255), anchor="mm")
    im.save(f"{root}/drawable-{n}/ic_status_{label}.png")
