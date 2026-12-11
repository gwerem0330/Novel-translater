import os, sys
from PIL import Image, ImageChops, ImageDraw

src, res = sys.argv[1], sys.argv[2]
im = Image.open(src).convert('RGBA')
white = Image.new('RGBA', im.size, (255, 255, 255, 255))
base = Image.alpha_composite(white, im).convert('RGB')
diff = ImageChops.difference(base, Image.new('RGB', base.size, (255, 255, 255))).convert('L').point(lambda v: 255 if v > 18 else 0)
art = base.crop(diff.getbbox() or (0, 0) + base.size)


def canvas(size, frac):
    c = Image.new('RGB', (size, size), (255, 255, 255))
    s = int(size * frac)
    w, h = art.size
    k = s / max(w, h)
    a = art.resize((max(1, round(w * k)), max(1, round(h * k))), Image.LANCZOS)
    c.paste(a, ((size - a.width) // 2, (size - a.height) // 2))
    return c


def masked(img, shape):
    size = img.width
    m = Image.new('L', (size * 4, size * 4), 0)
    d = ImageDraw.Draw(m)
    if shape == 'circle':
        d.ellipse((0, 0, size * 4 - 1, size * 4 - 1), fill=255)
    else:
        d.rounded_rectangle((0, 0, size * 4 - 1, size * 4 - 1), radius=int(size * 4 * 0.18), fill=255)
    m = m.resize((size, size), Image.LANCZOS)
    out = img.convert('RGBA')
    out.putalpha(m)
    return out


legacy = {'mdpi': 48, 'hdpi': 72, 'xhdpi': 96, 'xxhdpi': 144, 'xxxhdpi': 192}
fore = {'mdpi': 108, 'hdpi': 162, 'xhdpi': 216, 'xxhdpi': 324, 'xxxhdpi': 432}
for dpi in legacy:
    d = os.path.join(res, 'mipmap-' + dpi)
    os.makedirs(d, exist_ok=True)
    for f in os.listdir(d):
        if f.startswith('ic_launcher') and f.endswith('.webp'):
            os.remove(os.path.join(d, f))
    masked(canvas(legacy[dpi], 0.84), 'round').save(os.path.join(d, 'ic_launcher.png'))
    masked(canvas(legacy[dpi], 0.72), 'circle').save(os.path.join(d, 'ic_launcher_round.png'))
    canvas(fore[dpi], 0.60).save(os.path.join(d, 'ic_launcher_foreground.png'))

xml = ('<?xml version="1.0" encoding="utf-8"?>\n'
       '<adaptive-icon xmlns:android="http://schemas.android.com/apk/res/android">\n'
       '    <background android:drawable="@color/ic_launcher_background"/>\n'
       '    <foreground android:drawable="@mipmap/ic_launcher_foreground"/>\n'
       '</adaptive-icon>\n')
d = os.path.join(res, 'mipmap-anydpi-v26')
os.makedirs(d, exist_ok=True)
for n in ('ic_launcher.xml', 'ic_launcher_round.xml'):
    open(os.path.join(d, n), 'w', encoding='utf-8').write(xml)
d = os.path.join(res, 'values')
os.makedirs(d, exist_ok=True)
open(os.path.join(d, 'ic_launcher_background.xml'), 'w', encoding='utf-8').write(
    '<?xml version="1.0" encoding="utf-8"?>\n<resources>\n    <color name="ic_launcher_background">#FFFFFF</color>\n</resources>\n')
print('icons generated in', res)
