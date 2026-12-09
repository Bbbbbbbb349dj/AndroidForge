# Player330 1.46 (348) — Eclipse foundation increment — INCOMPLETE / UNTESTED

This is not delivery of the complete Eclipse handoff. No APK runtime tests or emulator sessions were run. Assembly/signature verification is not runtime proof.

## Implemented in this increment
- Native Discover For You / Hidden Gems / Catalogues / Preferences modes, reusing current catalogue pagination, cards, providers and persistent exclusions. Factual recommendation reasons; no prototype catalogue data.
- Profile-specific recorded-viewing ledger. Monotonic, active-playback intervals separate from media position/consumption; 15-second cumulative idempotent checkpoints, pause/buffer/seek-discontinuity/private/live/extras filtering, renderer/source discontinuity boundaries and profile-captured writes.
- Profile → Recorded watch time → Statistics: Activity / Taste / Habits, rolling week/month/year/all-time/custom dates, recorded time, consumed media time, sessions/averages/movie and episode counts/completions/rewatches/streak, daily bars, metadata rankings and local-time heatmap. Empty history is empty, not sample statistics. Existing historical estimates remain separate.
- Shared recommendation engine accepts bounded, recency-decayed actual active-time affinity and real titles loaded in Discover as well as Home.
- Compact native quick sheet with real metadata/artwork, progress, play/download source selection, Library chips, feedback, local rating/review and capability-gated existing provider ratings. Folder/collection management removed only from this sheet.
- Persistent profile-local Watch Next movie/episode queue: append/move next/reorder/remove/clear, Profile and player access, opt-in advance via existing resolver; entries removed only after actual playback begins so unavailable entries remain recoverable.
- Android subtitle viewport correction across Compose, Media3, primary ASS compositor, libmpv, Android Native and VLC layout. Root causes, implementation and unresolved native constraints are recorded in docs/nuvio-eclipse/SUBTITLE_VIEWPORT.md. Bottom margin and optional vertical positioning persist in existing appearance settings. No video shrinking/bars/font-size reduction used as a fix.
- Modern geometry aligned to handoff panel/page/button sizing without overriding user's theme/accent.

## Preservation
Same package com.nuvio.enhanced.player330 and pinned signer. No migration deletes existing progress, Library, collections, addons, downloaded media or settings. Existing Home remains default; recommendation rows stay opt-in. No player/download/extension backend replacement.

## Remaining work / limitations
- Full native Eclipse screen parity is NOT complete: full Profile hierarchy, source blacklist and outcomes, sleep timer, toolbar configuration, per-title player preferences, full player redesign, CW editor, and broader catalogue/remote candidate ingestion remain outstanding unless a later source increment explicitly implements them.
- Previous mpv wide Zoom and VLC session-change behavior still require device verification. No claim of native resize repair in this increment.
- Statistics start with this version, not retroactive estimates. Checkpoint latency can lose up to 15 seconds on abrupt process death. Uncertain playback transitions are conservatively undercounted; seeks smaller than renderer timing jitter are not distinguishable solely from engine snapshots. Completion is observed ≥90% position, not proof that every minute was watched. Recorded rewatch requires at least one minute in a later session after a recorded completion.
- Subtitle correction is source-reviewed but runtime-unverified. VLC native authored-ASS vertical overrides and dynamic font/style parity remain limited by its current Java API; arbitrary blocks physically larger than the screen are not automatically shrunk.
- No cross-device analytics sync or backup expansion. Statistics use metadata reported during playback and cannot invent missing genres/people/languages/countries. They currently omit subgenre breakdowns, rating trends and period comparisons. Ledger retention is unbounded; long-term storage compaction remains to implement.
- Recommendations still use existing explainable heuristic scoring and loaded candidate pools; not the complete normalized missing-aware weighted/provenance/caching/rate-limited pipeline in IMPLEMENTATION.md.
- Prior formal-suite failures remain unresolved. No all-screen accessibility/performance/lifecycle certification.

Design source: docs/nuvio-eclipse/IMPLEMENTATION.md, preview.html and 25 browser-rendered references from design commit 188d0dc415c937976ec1a594d3be56aa4887a718. Prototype Settings route has a fallback-rendering defect; written Settings contract takes precedence.
