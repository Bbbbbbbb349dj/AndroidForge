# Player330 1.46 (348) — Eclipse foundation increment — INCOMPLETE / UNTESTED

This is not delivery of the complete Eclipse handoff. No APK runtime tests or emulator sessions were run. Assembly/signature verification is not runtime proof.

## Implemented in this increment
- Native Discover For You / Hidden Gems / Catalogues / Preferences modes, reusing current catalogue pagination, cards, providers and persistent exclusions. Factual recommendation reasons; no prototype catalogue data.
- Profile-specific recorded-viewing ledger. Monotonic, active-playback intervals separate from media position/consumption; 15-second cumulative idempotent checkpoints, pause/buffer/seek-discontinuity/private/live/extras filtering, renderer/source discontinuity boundaries and profile-captured writes.
- Profile → Recorded watch time → Statistics: Activity / Taste / Habits, rolling week/month/year/all-time/custom dates, recorded time, consumed media time, sessions/averages/movie and episode counts/completions/rewatches/streak, daily bars, metadata rankings and local-time heatmap. Empty history is empty, not sample statistics. Existing historical estimates remain separate.
- Shared recommendation engine accepts bounded, recency-decayed actual active-time affinity and real titles loaded in Discover as well as Home.
- Modern geometry aligned to handoff panel/page/button sizing without overriding user's theme/accent.

## Preservation
Same package com.nuvio.enhanced.player330 and pinned signer. No migration deletes existing progress, Library, collections, addons, downloaded media or settings. Existing Home remains default; recommendation rows stay opt-in. No player/download/extension backend replacement.

## Remaining work / limitations
- Full native Eclipse screen parity is NOT complete: compact quick sheet, full Profile hierarchy, source blacklist and outcomes, persistent Watch Next/autoadvance, sleep timer, toolbar configuration, per-title player preferences, full player redesign, CW editor, and broader catalogue/remote candidate ingestion remain outstanding unless a later source increment explicitly implements them.
- Previous mpv wide Zoom and VLC session-change behavior still require device verification. No claim of native resize repair in this increment.
- Statistics start with this version, not retroactive estimates. Checkpoint latency can lose up to 15 seconds on abrupt process death. Uncertain playback transitions are conservatively undercounted; seeks smaller than renderer timing jitter are not distinguishable solely from engine snapshots. Completion is observed ≥90% position, not proof that every minute was watched. Recorded rewatch requires at least one minute in a later session after a recorded completion.
- No cross-device analytics sync or backup expansion. Statistics use metadata reported during playback and cannot invent missing genres/people/languages/countries. They currently omit subgenre breakdowns, rating trends and period comparisons. Ledger retention is unbounded; long-term storage compaction remains to implement.
- Recommendations still use existing explainable heuristic scoring and loaded candidate pools; not the complete normalized missing-aware weighted/provenance/caching/rate-limited pipeline in IMPLEMENTATION.md.
- Prior formal-suite failures remain unresolved. No all-screen accessibility/performance/lifecycle certification.

Design source: docs/nuvio-eclipse/IMPLEMENTATION.md, preview.html and 25 browser-rendered references from design commit 188d0dc415c937976ec1a594d3be56aa4887a718. Prototype Settings route has a fallback-rendering defect; written Settings contract takes precedence.
