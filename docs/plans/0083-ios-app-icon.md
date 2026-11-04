# 0083 — iOS app icon

status: accepted

## Decision

Wata's iOS bundlers currently omit icon files and icon metadata. Adapt the
existing pixel-art handset to a warm cream background, as the owner requested.
Keep the device's screen, grille, outlines and shadows dark. Store an opaque,
square 1024-pixel master in `wata-ios/AppIcon.png`; builds only resize it and
iOS applies the corner mask.

Both the simulator and device bundlers call one helper that packages iPhone
20, 29, 40 and 60-point icons at 2x and 3x, then adds `CFBundleIcons` metadata
before signing. This follows the working direct-PNG bundling in Wodedou.
The simulator also displays the app name Wata beneath its icon.

## Files

- `wata-ios/AppIcon.png`: commit the cream-background handset master, adapted
  from the existing artwork with ImageGen.
- `tools/ios_icons.py`: share icon packaging between both iOS bundlers.
- `tools/simrun.py`, `tools/ios-device.py`: include the icons and metadata.
- `docs/design/wata-ios.md`: document the master and bundling.

## Verification

Inspect the master and small renditions. Verify that both actual bundlers
write metadata naming existing PNGs of the expected dimensions, that those
PNGs have no alpha channel, and that the simulator bundle's signature verifies.
Install that bundle in the existing custom simulator and inspect its Home
Screen icon. Reuse the current simulator executable: this change affects only
bundle resources and metadata. Confirm the macOS renderer stays unchanged.

## Out of scope

Compiler repins, application behavior, watch icons, physical-device installation,
provisioning and App Store distribution. The existing macOS artwork and renderer
stay unchanged.
