# Resize control follow-up — source correction, not device acceptance

The user reports that the resize button in the v1.29 APK does not visibly resize the playing video. The previously delivered settings-sync correction did not establish that native video rendering actually changed on the user's device. Existing native Fit/Fill/Zoom mappings were already present; their presence alone was not a verified fix.

## Source changes

- Add an explicit `PlayerEngineController.setResizeMode` operation, called by the resize action immediately after resetting manual zoom.
- Reapply desired mode when the active controller is attached/replaced or the selected resize mode changes; do not recreate the player, source or playback route.
- ExoPlayer and embedded CloudStream update the real PlayerView resize mode and schedule remeasurement of its existing native content frame/video surface at the current bounds. This addresses the embedded-AndroidView requestLayout propagation path; it is not a proven diagnosis of the reported device failure.
- CloudStream retains the desired mode across player attachment.
- VLC calls its native scale-mode operation after manual-zoom reset; mpv and iOS receive the explicit renderer operation as well as their existing declarative updates.

## Limits

No optional tests, compilation, APK packaging, visual comparisons or device verification have been run for this follow-up. The downloadable v1.29 APK built from `4c65692` does not include these source changes. Actual failure attribution still needs the user's active engine and reproduction details. Remote cast receivers and letterboxing encoded into the video are distinct from the local renderer's aspect-ratio controls.

No additional interface redesign or preference reset is included. Restore Original UI remains available in Settings → Appearance → Interface Style.
