# hero-dark.png / feat-dark.png -> docs/readme/*.webp (what the README shows).
import os
from PIL import Image
here = os.path.dirname(os.path.abspath(__file__))
for n in ("hero-dark", "feat-dark"):
    Image.open(os.path.join(here, n + ".png")).save(os.path.join(here, "../../docs/readme", n + ".webp"), "WEBP", quality=88, method=6)
