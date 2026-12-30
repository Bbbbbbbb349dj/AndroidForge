# Nuvio 1.70 (372) — native CloudStream runtime parity pass

Base: `ba9718ca1d819a91512391f0a2cd26accec9bd74` (372 stability). The official
CloudStream runtime API already embedded in Android full is version 4.8.0,
revision `3496e5f8d2ebae4c1b5bdf264782f58375c1eb06`. Its SHA-256 is
`b67a4384bea1f4072123b86c5f164471422d9c6c12845d5067f12db44674d427`.
Do not mix a newer API library with host code compiled against this snapshot.

## Implemented in this pass
- Typed native repository/repository-list APIs, real installed metadata and native
  URL resolution, repository-registration notifications and coalesced reconciliation.
- Upstream host ABI models for plugin metadata, `TextUtilKt` including nullable
  factories and List-based resource arguments, generic JSON preferences, native
  video action registration, ResultEpisode, LinkLoadingResult and SubtitleData.
- Initial plugin lifecycle notifications and subsequent load events, plugin-owned
  listener cleanup, exact package ownership for unloading, and idempotent
  loadSinglePlugin instead of unconditional reload. Dependency requests made
  inside initialization are deferred rather than blocking the loader mutex.
- Stable application preference context; settings callback stays on main,
  while package loading/capability discovery runs on IO. Existing per-viewer
  preferences, verification, read-only DEX requirement and network guards remain.
- Streaming SHA-256 on native packages instead of loading the entire package into
  the heap; removed automatic seeding of 24-way provider concurrency on new
  configurations (existing extension preferences are not overwritten).
- Raw provider load routes are attempted before relative URL correction. Exact
  numeric titles such as Blade Runner 2099 are not mistaken for release year
  2099 when the catalogue independently supplies an actual release date.
- Added host ABI and route regression tests (not executed in this environment).

## Explicitly not complete
This is not an assertion of full CloudStream host parity. The extension API
binary and Android host ABI are distinct. Additional host services still need
implementation, including the original GeneratorPlayer/Fragment hooks
(StreamBoost currently retains an explicit incompatibility guard), account
sync providers and their user authorization flows, external-player result
callbacks, presentation of native custom video actions in Nuvio UI, optional
player and navigation callbacks, and exhaustive binary dependency verification.
The action API supports native registration/typed invocation, but Nuvio has not
added a custom-action UI or mapped external player watched-position results.
Native repository discovery does not authorize downloaded code execution or
arbitrary plugin-driven package deletion.

No external app, UI redesign, APK publication, player swap, new application ID,
version change or data migration was performed. The full build still uses
the official embedded API with Nuvio's existing Media3/VLC paths; the Play Store
and iOS runtimes do not start executing Android DEX.

## Verification status
- Verified the embedded AAR hash matches its pinned manifest; verified key class
  entries exist and the new host classes do not duplicate AAR classes.
- `git diff --check` passed.
- Attempted `./gradlew -Pnuvio.android.distribution=full :composeApp:compileAndroidMain --no-daemon --console=plain`.
  Gradle bootstrap failed before compilation (network unreachable downloading
  Gradle 9.8.2); this machine has no preinstalled Android SDK.
- Compile, unit tests, plugin installation, native settings, playback and device
  verification remain required. No claim of successful StreamPlay or StreamBoost
  operation, no claim that the reported Blade Runner issue is fixed on device.

## Next acceptance gate
Build Android full on an isolated runner; execute
`CloudStreamNativeHostAbiTest`, `CloudStreamMatchTest` and existing CloudStream
host/regression suites. Use synthetic/native fixture plugins for registration,
native resources, events, dependency lookup, repository discovery, opaque
episode data, callback cancellation, and repeated install/disable/enable/unload.
Test authorized sources on Android 16 with task-specific diagnostics, including
matching an externally-originated catalogue item to the same native provider
episode route, and build a signed APK for device validation only after approval.

## Follow-up: native source actions and playback integration (372)

The integration branch incorporates the later 372 stability fixes from
`bca6bf43aedfa9f31926959013638186cf550442`. No version or application ID
change was made.

- Original native extractor results now receive a short-lived bounded handle
  carried through the Nuvio stream adapter. Native action dispatch resolves the
  precise selected link, opaque episode route and originating API, not a
  reconstructed URL or the most recently opened episode.
- The existing source long-press sheet discovers registered compatible native
  actions. It invokes only the explicitly selected mirror, preserves the
  associated subtitle headers, and revalidates the action and source before
  execution. Unsupported platforms do not expose the actions.
- Added the native `OpenInAppAction` entry points. Result-producing actions use
  an Activity result launcher; valid position/duration reports flow through
  Nuvio's existing watch-progress repository. Missing, invalid or stale results
  do not create progress, and disabled/unloaded extensions cannot report it.
  Results are not restored after process death. Custom result callbacks may
  synchronously report their own position instead of the generic parser.
- Original links and interceptor registrations are scoped to the current
  profile and removed on unload. A provider interceptor cannot run for an
  unrelated profile/origin. Native ABI failures are classified by stage with
  bounded host-class symbols rather than persisting credential-bearing messages.
- Added focused ABI and adapter regression cases and a nativeCloudStream test
  suite. Full Android compilation and device testing are still required.

Limits: the existing action menu is intentionally **single selected mirror**;
multi-source temporary playlist generation and native GeneratorPlayer Fragment
hooks are not implemented. Sync-account service expansion was deferred at the
user's request. Existing Nuvio tracking services, player engines, downloads,
and user data are not replaced. No APK has been published.

## Follow-up: settings discovery and native plugin dependencies

- Settings discovery on repository/list rows no longer initializes plugins.
  Already registered settings callbacks are recognized; otherwise a bounded,
  cached streaming DEX metadata scan detects setter references. A hint is
  not proof that the callback is registered. Explicit open still checks it.
- The fallback configuration inspector bounds DEX, reflection, and preference
  enumeration. Edits target the selected extension preference file or its
  discovered JSON folder, validate primitive types and reject host preference
  names rather than writing the same key to multiple guessed stores.
- Exact native dependency identity matching prefers the requesting repository.
  Ambiguous, disabled, incompatible and cyclic requests are rejected; nested
  same-thread initialization uses readiness tracking and restores the enclosing
  loading registry. Cross-thread requests during initialization are bounded and
  queued without returning a false success. Native plugin classloader parity
  for arbitrary cross-plugin classes is not guaranteed.
- Configuration capability revisions refresh the existing settings affordance
  without a screen redesign. Added synthetic DEX and dependency-resolution
  regression tests to the focused workflow.

Previous native source action implementation passed Android compilation and
focused tests (workflow 52676994467). The changes above require a new validation
run. No signed or published APK, version change, or tracking-account expansion
is part of this pass. Native GeneratorPlayer Fragment hooks remain outstanding;
this is not a claim of universal extension compatibility.
