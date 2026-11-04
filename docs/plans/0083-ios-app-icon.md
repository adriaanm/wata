# 0083 — iOS app icon

status: accepted

## Decision

Wata's iOS bundlers currently omit icon files and icon metadata. Reuse the
existing pixel-art handset and its macOS crop, scale and near-black plate.
Generate an opaque, square 1024-pixel iOS master; iOS applies the corner mask.
Keep the master in `wata-ios/AppIcon.png` and commit it so builds only resize it.

Both the simulator and device bundlers call one helper that packages iPhone
20, 29, 40 and 60-point icons at 2x and 3x, then adds `CFBundleIcons` metadata
before signing. This follows the working direct-PNG bundling in Wodedou.
The simulator also displays the app name Wata beneath its icon.

## Files

- `tools/mac-icon.py`: expose the existing renderer without running its CLI
  on import; support a square, opaque RGB output without changing macOS output.
- `tools/ios_icons.py` and `justfile`: regenerate the master with `just ios-icon`
  and share icon packaging between both iOS bundlers.
- `tools/simrun.py`, `tools/ios-device.py`: include the icons and metadata.
- `docs/design/wata-ios.md`: document the source, regeneration and bundling.

## Verification

Inspect the master and small renditions. Verify that both actual bundlers
write metadata naming existing PNGs of the expected dimensions, that those
PNGs have no alpha channel, and that the simulator bundle's signature verifies.
Install that bundle in the existing custom simulator and inspect its Home
Screen icon. Reuse the current simulator executable: this change affects only
bundle resources and metadata. Confirm the macOS renderer remains byte-identical.

## Out of scope

New artwork, compiler repins, application behavior, watch icons, physical-device
installation, provisioning and App Store distribution.
