"""Read the saved town snapshot and render a coordinate plan for two schematics."""

from pathlib import Path
import json
import sys

HERE = Path(__file__).resolve().parent
ROOT = HERE.parents[1]
sys.path.insert(0, str(ROOT / "local"))
from annotate_overworld import read_blocks, X0, Z0, Y0, np, Image, ImageDraw, ImageFont

blocks, names = read_blocks(HERE / "reference")
np.savez_compressed(HERE / "reference/layout.npz", blocks=blocks, names=np.array(names))
empty = np.isin(blocks, [i for i, n in enumerate(names) if n.endswith("air") or n.endswith("barrier")])
palette = []
for n in names:
    if n.endswith("air") or n.endswith("barrier"): c = (21, 27, 34)
    elif "leaves" in n: c = (46, 88, 58)
    elif n.endswith("grass_block"): c = (102, 137, 76)
    elif "water" in n: c = (53, 114, 155)
    elif "oxidized" in n or "cyan" in n: c = (50, 154, 151)
    elif "copper" in n: c = (166, 130, 78)
    elif "glass" in n: c = (139, 194, 210)
    elif "dark_oak" in n: c = (91, 69, 48)
    elif "spruce" in n: c = (146, 111, 73)
    elif "terracotta" in n or "calcite" in n or "quartz" in n: c = (226, 210, 183)
    elif n.endswith("bricks"): c = (157, 95, 77)
    elif "stone" in n or "andesite" in n: c = (132, 139, 143)
    elif "gravel" in n or "dirt" in n: c = (146, 129, 105)
    elif "lantern" in n: c = (251, 196, 75)
    else: c = (173, 146, 132)
    palette.append(c)
palette = np.array(palette, dtype=np.uint8)
low, high = 63 - Y0, 119 - Y0
top = high - 1 - np.argmax(~empty[low:high][::-1], axis=0)
zz, xx = np.indices(top.shape)
rgb = palette[blocks[top, zz, xx]].astype(float)
rgb *= np.clip(0.85 + ((top + Y0) - 64) / 80, 0.8, 1.15)[:, :, None]
image = Image.fromarray(np.clip(rgb, 0, 255).astype(np.uint8))
xa, xb, za, zb, scale = -82, 106, -50, 38, 7
crop = image.crop((xa - X0, za - Z0, xb + 1 - X0, zb + 1 - Z0)).resize(((xb-xa+1)*scale,(zb-za+1)*scale),Image.Resampling.NEAREST)
canvas = Image.new("RGB", (crop.width+100,crop.height+120), "#161d25")
canvas.paste(crop,(60,60)); draw=ImageDraw.Draw(canvas); font=ImageFont.truetype("C:/Windows/Fonts/consola.ttf",16)
draw.text((60,15),"CURRENT TOWN / saved block top view / NORTH UP",font=font,fill="white")
for x in range(-80,107,10):
    px=60+(x-xa)*scale; draw.line((px,60,px,60+crop.height),fill="#545e5c",width=1); draw.text((px,40),str(x),font=font,anchor="mm",fill="white")
for z in range(-50,39,10):
    pz=60+(z-za)*scale; draw.line((60,pz,60+crop.width,pz),fill="#545e5c",width=1); draw.text((45,pz),str(z),font=font,anchor="rm",fill="white")
canvas.save(HERE/"reference/town-sites.png")
print("Saved reference/layout.npz and reference/town-sites.png")
