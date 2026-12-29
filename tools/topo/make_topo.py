"""Generates the app's topo-contour background (white lines on transparent; the app tints them per theme).

Fractal noise -> dense contour lines with a heavier "index" line every 5th level, like a USGS sheet.
Run: python3 tools/topo/make_topo.py  (writes app/src/main/res/drawable-nodpi/topo_lines.webp)
"""
import numpy as np, matplotlib
matplotlib.use("Agg")
import matplotlib.pyplot as plt
from pathlib import Path

W, H, SEED = 1080, 1920, 7
rng = np.random.default_rng(SEED)

def band(n, scale):
    # random field low-passed in Fourier space to features about `scale` px wide
    f = np.fft.rfft2(rng.standard_normal((H, W)))
    ky = np.fft.fftfreq(H)[:, None]; kx = np.fft.rfftfreq(W)[None, :]
    b = np.fft.irfft2(f * np.exp(-((kx**2 + ky**2) * (2 * np.pi * scale) ** 2 / 2)), s=(H, W))
    return b / b.std()

z = sum(band(1, s) * w for s, w in [(170, 1.0), (70, 0.35), (25, 0.06)])
z = (z - z.min()) / (z.max() - z.min())
levels = np.linspace(0, 1, 100)

fig = plt.figure(figsize=(W / 100, H / 100), dpi=100)
ax = fig.add_axes([0, 0, 1, 1]); ax.axis("off")
ax.contour(z, levels=levels[np.arange(100) % 5 != 0], colors="white", linewidths=0.7, alpha=0.75)
ax.contour(z, levels=levels[::5], colors="white", linewidths=1.6)
ax.set_xlim(0, W); ax.set_ylim(H, 0)
out = Path(__file__).resolve().parents[2] / "app/src/main/res/drawable-nodpi/topo_lines.webp"
out.parent.mkdir(parents=True, exist_ok=True)
png = out.with_suffix(".png")
fig.savefig(png, transparent=True, dpi=100)
from PIL import Image
Image.open(png).save(out, "WEBP", quality=70, method=6); png.unlink()
print(out, out.stat().st_size // 1024, "KB")
