# Player330 1.70 (372) candidate

Base 957862a, 1.68 (370). Work is isolated to nuvio-170-rc. See REQUIREMENTS.md for the numbered scope.

- 1. Base verified. In-place upgrade blocked on original signer.
- 2–6 and 16. Changes include insets, wrapping, Home catalogue placement, folder art, list summaries, queue presentation and batch review. Compare all states against v4 on device, including small landscape and enlarged text. Confirm queue restoration and duplicate handling.
- 7, 8, 10. Partial visual changes to phone hero, source rows and timeline. Complete native comparison and remaining design work.
- 9. Regular and player filters share a saved choice for reported audio. Batch preferences are separate. Check multi-audio, missing tags and subtitles.
- 11–12. VLC active track selection and reduced source-list work need real playback, adaptive switching and touch profiling.
- 13. StreamBoost compatibility check can skip the entire incompatible plugin. Recheck settings on compatible extensions.
- 14–15. Standalone regression suites passed. Verify playback history with old episode keys and both routes, existing/new downloads, corrections after restart and poster retrieval.
- 17–18. Device performance, migration, visual review and release verification outstanding.

No emulator or phone results. An isolated test install cannot prove data migration.

## ARM64 preview update
The branch now shares an audio filter across source selection, player and batch planning. It honors the remember-choices preference, distinguishes unknown and multi-audio labels, and ignores explicit subtitle segments. The details screen has revised hero proportions, action corners and synopsis type. Source rows include technical metadata. Player changes include the high-contrast 72 dp transport control, 56 dp seek buttons and renderer-first Media3 resolution. Device behavior and exact visual parity remain unconfirmed. The current workflow packages a separate debug install without running tests at the user's request.
