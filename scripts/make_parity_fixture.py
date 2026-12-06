"""Writes a synthetic test image and the Python reference results for it,
so the Kotlin pipeline can be checked against this one."""
import json

import numpy as np
from PIL import Image, ImageDraw

from clip_ref import ROOT, Clip, preprocess

rng = np.random.default_rng(7)
w, h = 480, 320
y, x = np.mgrid[0:h, 0:w]
base = np.stack([x * 255 / w, y * 255 / h, (x + y) * 127 / (w + h) + 64], axis=-1)
base += rng.normal(0, 12, base.shape)
img = Image.fromarray(np.clip(base, 0, 255).astype(np.uint8), "RGB")
d = ImageDraw.Draw(img)
d.ellipse((60, 40, 220, 200), fill=(220, 40, 40))
d.rectangle((260, 120, 440, 290), fill=(30, 160, 60))
d.line((0, 300, 480, 20), fill=(250, 250, 250), width=9)

out_dir = ROOT / "core/src/test/resources/parity"
out_dir.mkdir(parents=True, exist_ok=True)
img.save(out_dir / "synthetic.png")

pixels = preprocess(img)[0]
emb = Clip(with_text=False).image(img)
(out_dir / "expected.json").write_text(json.dumps({
    "pixel_checksums": [float(pixels[c].sum()) for c in range(3)],
    "pixel_samples": {f"{c},{yy},{xx}": float(pixels[c, yy, xx]) for c, yy, xx in [(0, 0, 0), (1, 128, 128), (2, 255, 255), (0, 200, 37), (1, 10, 250)]},
    "embedding": [float(v) for v in emb],
}))
print("wrote", out_dir)
