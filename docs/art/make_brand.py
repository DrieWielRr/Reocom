"""Draws the logo (same shapes as logo.svg) into the integration's brand/ folder, where Home Assistant looks for its icon.

Run: python3 docs/art/make_brand.py   (needs Pillow)
"""
import math
from pathlib import Path

from PIL import Image, ImageDraw

OUT = Path(__file__).resolve().parents[2] / "custom_components" / "reocom" / "brand"
BLUE, WHITE = (3, 169, 244, 255), (255, 255, 255, 255)
SS = 8  # supersampling, for smooth edges


def draw(size: int) -> Image.Image:
    n = size * SS
    k = n / 108  # logo units to pixels
    image = Image.new("RGBA", (n, n), (0, 0, 0, 0))
    d = ImageDraw.Draw(image)
    d.rounded_rectangle((0, 0, n - 1, n - 1), radius=24 * k, fill=BLUE)
    s, ox, oy = 2.75 * k, 21.4 * k, 21 * k

    def pt(x, y):
        return ox + x * s, oy + y * s

    def circle(cx, cy, r, fill):
        (x, y), rr = pt(cx, cy), r * s
        d.ellipse((x - rr, y - rr, x + rr, y + rr), fill=fill)

    # The doorbell body with the lens and the button cut out, then the lens' centre.
    (x0, y0), (x1, y1) = pt(3, 2), pt(14, 22)
    d.rounded_rectangle((x0, y0, x1, y1), radius=3 * s, fill=WHITE)
    circle(8.5, 7.5, 3.3, BLUE)
    circle(8.5, 16.2, 1.9, BLUE)
    circle(8.5, 7.5, 1.4, WHITE)

    # The two sound waves: arcs of circles with round ends.
    for x, half, r, width in ((17.2, 3.4, 5.2, 1.9), (20.1, 6.6, 9.2, 1.9)):
        cx = x - math.sqrt(r * r - half * half)
        angle = math.degrees(math.asin(half / r))
        (px, py), rr = pt(cx, 12), (r + width / 2) * s  # PIL strokes inward from the box
        d.arc((px - rr, py - rr, px + rr, py + rr), -angle, angle, fill=WHITE, width=round(width * s))
        for sign in (-1, 1):
            ex, ey = cx + r * math.cos(math.radians(angle)), 12 + sign * half
            circle(ex, ey, width / 2, WHITE)
    return image.resize((size, size), Image.LANCZOS)


OUT.mkdir(parents=True, exist_ok=True)
for name, size in (("icon.png", 256), ("icon@2x.png", 512), ("logo.png", 256), ("logo@2x.png", 512)):
    draw(size).save(OUT / name, optimize=True)
print("written to", OUT)
