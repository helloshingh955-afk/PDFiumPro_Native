from PIL import Image, ImageDraw
import os

img = Image.open("app_logo.png").convert("RGBA")
resample = getattr(Image, "Resampling", Image).LANCZOS

def make_square(im, size, fill_ratio, bg_rgba):
    canvas = Image.new("RGBA", (size, size), bg_rgba)
    target = max(1, int(round(size * fill_ratio)))
    w, h = im.size
    scale = min(target / float(w), target / float(h))
    nw, nh = max(1, int(round(w * scale))), max(1, int(round(h * scale)))
    resized = im.resize((nw, nh), resample)
    canvas.alpha_composite(resized, ((size - nw) // 2, (size - nh) // 2))
    return canvas

densities = {
    "mdpi": (48, 108),
    "hdpi": (72, 162),
    "xhdpi": (96, 216),
    "xxhdpi": (144, 324),
    "xxxhdpi": (192, 432),
}

WHITE = (255, 255, 255, 255)
TRANSP = (0, 0, 0, 0)

for name, (leg, fg) in densities.items():
    out_dir = f"app/src/main/res/mipmap-{name}"
    os.makedirs(out_dir, exist_ok=True)
    make_square(img, leg, 0.84, WHITE).convert("RGB").save(f"{out_dir}/ic_launcher.png", "PNG")

    rd = make_square(img, leg, 0.78, WHITE)
    mask = Image.new("L", (leg, leg), 0)
    ImageDraw.Draw(mask).ellipse((0, 0, leg - 1, leg - 1), fill=255)
    rd_out = Image.new("RGBA", (leg, leg), TRANSP)
    rd_out.paste(rd, (0, 0), mask)
    rd_out.save(f"{out_dir}/ic_launcher_round.png", "PNG")

    make_square(img, fg, 0.62, TRANSP).save(f"{out_dir}/ic_launcher_foreground.png", "PNG")

print("✅ Icons generated for all densities")
