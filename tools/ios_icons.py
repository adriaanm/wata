"""Package PNG icons for hand-built iPhone bundles."""

import pathlib
import subprocess

HERE = pathlib.Path(__file__).resolve().parent
ICON = HERE.parent / "wata-ios" / "AppIcon.png"


def bundle_icons(app):
    """Copy iPhone icon renditions and return their Info.plist metadata."""
    names = []
    for points in (20, 29, 40, 60):
        name = f"AppIcon{points}x{points}"
        names.append(name)
        for scale in (2, 3):
            pixels = str(points * scale)
            subprocess.run([
                "sips", "-z", pixels, pixels, str(ICON), "--out",
                str(pathlib.Path(app) / f"{name}@{scale}x.png"),
            ], check=True, stdout=subprocess.DEVNULL)
    return {"CFBundleIcons": {"CFBundlePrimaryIcon": {
        "CFBundleIconFiles": names, "UIPrerenderedIcon": True,
    }}}
