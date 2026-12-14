"""Generate 300 dpi test charts for the DNP DP-QW410 printer spike.

Usage: python make_test_images.py [out_dir]

Writes one PNG per page size we care about. Each chart has a 0.1" border
grid, colour and grey patches, a skin-tone strip, fine-line detail and
dashed markers where the printer's "-divN" cut modes should cut, so a
photo of the print shows bleed, colour and cut accuracy at a glance.
"""
import sys
from pathlib import Path

from PIL import Image, ImageDraw, ImageFont

DPI = 300

# name -> (width_in, height_in, cuts). Gutenprint PageSize in points is w{w*72}h{h*72}.
SIZES = {
    "4.5x8": (4.5, 8, 1),
    "4.5x8-div2": (4.5, 8, 2),
    "4.5x8-div4": (4.5, 8, 4),
    "4.5x6": (4.5, 6, 1),
    "4.5x6-div2": (4.5, 6, 2),
    "4.5x6-div3": (4.5, 6, 3),
    "4x6": (4, 6, 1),
    "4x6-div2": (4, 6, 2),
    "4x6-div3": (4, 6, 3),
    "4x8": (4, 8, 1),
    "4x8-div2": (4, 8, 2),
    "4x8-div4": (4, 8, 4),
}

PATCHES = [
    (255, 0, 0), (0, 255, 0), (0, 0, 255),
    (0, 255, 255), (255, 0, 255), (255, 255, 0),
    (0, 0, 0), (255, 255, 255),
]
SKIN = [(255, 224, 196), (234, 192, 134), (198, 134, 66), (141, 85, 36), (90, 56, 37)]


def font(px: int):
    for name in ("arial.ttf", "DejaVuSans.ttf"):
        try:
            return ImageFont.truetype(name, px)
        except OSError:
            pass
    return ImageFont.load_default()


def chart(name: str, w_in: float, h_in: float, cuts: int) -> Image.Image:
    w, h = int(w_in * DPI), int(h_in * DPI)
    img = Image.new("RGB", (w, h), "white")
    d = ImageDraw.Draw(img)

    # 0.1" grid, darker every inch, edge-to-edge to show bleed/crop.
    step = DPI // 10
    for x in range(0, w, step):
        d.line([(x, 0), (x, h)], fill=(120, 120, 120) if x % DPI == 0 else (225, 225, 225), width=1)
    for y in range(0, h, step):
        d.line([(0, y), (w, y)], fill=(120, 120, 120) if y % DPI == 0 else (225, 225, 225), width=1)
    d.rectangle([0, 0, w - 1, h - 1], outline=(255, 0, 0), width=3)

    panel_h = h // cuts
    for i in range(cuts):
        top = i * panel_h
        pad = DPI // 5
        d.text((pad, top + pad), f"Tenon QW410 test  {name}  panel {i + 1}/{cuts}", fill="black", font=font(42))
        d.text((pad, top + pad + 55), f"{w}x{h}px @ {DPI}dpi", fill=(80, 80, 80), font=font(30))

        # Colour patches.
        size = (w - 2 * pad) // len(PATCHES)
        y0 = top + pad + 110
        for j, c in enumerate(PATCHES):
            d.rectangle([pad + j * size, y0, pad + (j + 1) * size - 4, y0 + size], fill=c, outline="black")
        # Grey ramp.
        y1 = y0 + size + 20
        steps = 16
        gw = (w - 2 * pad) / steps
        for j in range(steps):
            g = round(255 * j / (steps - 1))
            d.rectangle([pad + j * gw, y1, pad + (j + 1) * gw, y1 + size // 2], fill=(g, g, g))
        # Skin tones (the thing guests notice first).
        y2 = y1 + size // 2 + 20
        sw = (w - 2 * pad) // len(SKIN)
        if y2 + size // 2 < top + panel_h - pad:
            for j, c in enumerate(SKIN):
                d.rectangle([pad + j * sw, y2, pad + (j + 1) * sw - 4, y2 + size // 2], fill=c)
        # Fine lines (1px / 2px / 3px) for sharpness.
        y3 = y2 + size // 2 + 30
        if y3 + 60 < top + panel_h - pad:
            for k, lw in enumerate((1, 2, 3)):
                x0 = pad + k * (w - 2 * pad) // 3
                for n in range(0, 80, lw * 2):
                    d.line([(x0 + n, y3), (x0 + n, y3 + 60)], fill="black", width=lw)

    # Expected cut positions.
    for i in range(1, cuts):
        y = i * panel_h
        for x in range(0, w, 40):
            d.line([(x, y), (x + 20, y)], fill=(255, 0, 0), width=4)
    return img


def main() -> None:
    out = Path(sys.argv[1] if len(sys.argv) > 1 else Path(__file__).parent / "out")
    out.mkdir(parents=True, exist_ok=True)
    for name, (w_in, h_in, cuts) in SIZES.items():
        path = out / f"test_{name}.png"
        chart(name, w_in, h_in, cuts).save(path, dpi=(DPI, DPI))
        print(path)


if __name__ == "__main__":
    main()
