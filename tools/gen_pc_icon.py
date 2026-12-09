"""Generates pc-server/deskvr.ico (tray + exe icon): DeskVR glass tile with a headset glyph."""
import os

from PIL import Image, ImageDraw

HERE = os.path.dirname(os.path.abspath(__file__))
S = 256
img = Image.new("RGBA", (S, S), (0, 0, 0, 0))
grad = Image.new("RGBA", (S, S))
for y in range(S):
    t = y / (S - 1)
    c = (int(40 + 39 * (1 - t)), int(90 + 50 * (1 - t)), int(230 + 25 * (1 - t)), 255)
    ImageDraw.Draw(grad).line([(0, y), (S, y)], fill=c)
mask = Image.new("L", (S, S), 0)
ImageDraw.Draw(mask).rounded_rectangle([8, 8, S - 8, S - 8], radius=56, fill=255)
img.paste(grad, (0, 0), mask)
d = ImageDraw.Draw(img)
d.rounded_rectangle([44, 92, S - 44, 176], radius=34, fill=(255, 255, 255, 240))
d.ellipse([70, 112, 120, 156], fill=(40, 90, 230, 255))
d.ellipse([136, 112, 186, 156], fill=(40, 90, 230, 255))
d.polygon([(112, 176), (128, 150), (144, 176)], fill=(40, 90, 230, 255))
out = os.path.join(HERE, "..", "pc-server", "deskvr.ico")
img.save(out, sizes=[(16, 16), (24, 24), (32, 32), (48, 48), (64, 64), (128, 128), (256, 256)])
print("wrote", out)
