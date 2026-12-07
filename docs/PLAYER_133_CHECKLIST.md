# Android player 1.33 / 330 — implementation checklist

Base: production playback fixes in73bf52a retained on arena/3ce57ebf-androidforge.
No optional tests, regression tests, benchmarks, device runs, or unrelated test repairs.
Source implementation is not runtime certification. Final release is not yet delivered.

## Integrated source (compiler result below; final companion/config follow-up pending)
- [x]16dp timeline/action separation; compact right timestamp above track, left ending time; floating runtime pill removed. Standard/legacy/fold branches.
- [x]Existing persisted left/right back preference anchors to actual header edges; metadata reserves space.
- [x]Active-source Download action with existing queue/status/pause/resume; selected URL/headers/provider/audio/subtitles/identity snapshot.
- [x]Finite supported HLS/static DASH representation bytes + local mux; progressive MP4/MKV/WebM existing transfer retained. No DRM bypass.
- [x]Scoped opaque subtitle modal, close action, independent scrolling rails, preserved appearance/AutoSync controls; ordinary controls hidden.
- [x]CloudStream subtitle-only callbacks published without count throttling; player subscribes by extension+link identity; relative subtitle URL and referrer mapping preserved.
- [x]Independent documented OpenSubtitles API client, encrypted API key/account token configuration. No AI endpoints/models.
- [x]Automatic English discovery after video starts, explicit-selection protection, cancellation, cache-first lookup, strict identity/episode/conflict checks, high-confidence release/hash selection.
- [x]Medium-confidence results offered manually when relaxed suggestions enabled. No fuzzy-only automatic loading.
- [x]Private exact-release subtitle cache; validated downloaded sidecars and per-track saved delay; downloaded files work without provider connection.
- [x]Persistent skip metadata associated with existing download records; queue-time lookup, local-duration validation, offline player registration, existing skip controller/autoskip/chapter integration.
- [x]Missing skip metadata background backfill on connectivity and manual refresh without video redownload.
- [x]Existing local/downloaded next-episode route retained; subtitles and skip data load on local source switch.
- [x]Bottom Control Row Background: Transparent/Solid/Translucent/Frosted fallback; opacity/color/radius/padding, live preview, persisted existing profile settings.
- [x]Full Android source compilation at400f50b: Actions47807590552, compileAndroidMain succeeded. No tests run.
- [ ]Final companion/config follow-up compilation and signed packaging.
- [ ]Signer restoration and signed release download.

## Real boundaries / unresolved acceptance
- Original build320 release key is unavailable. Recovery signer is pinned84a49db3…63c04b; no new identity may replace it.
- Recipient private key/offline signing ZIP from the previous delivery is not present in this restored workspace. The temporary signing cache was deliberately deleted after build321. Hosted CI secrets cannot be enumerated by this integration. Restore the private offline backup to trusted CI to sign with that identity; never publish signing credentials.
- OpenSubtitles needs the user's legitimate application API key and account. Without them: provider unavailable, not fabricated results. Account quotas apply.
- Unknown anime absolute/season numbering is rejected rather than guessed; missing reliable IDs/release evidence means no automatic subtitle. Correct subtitles may not exist.
- Automatic synchronization delegates to existing AutoSync and its own eligibility/settings. Not every cut can be aligned. No transcription/translation added.
- Adaptive offline mux supports finite single-period DASH with a usable index and unambiguous selected representations; finite supported HLS. DRM/live/multi-period/ambiguous representation layouts are rejected. Unsupported mux codecs depend on Android MediaMuxer; no transcoding server.
- Skip providers often lack release/edition evidence. Offline use requires matched container chapters or a provider duration within1500ms of the actual local file. IntroDB/AniSkip results without duration evidence remain unavailable offline rather than being certified by stamping the current video duration. Provider-to-edition accuracy cannot be invented. No arbitrary skip intervals are synthesized.
- No runtime or physical-device verification is claimed.
