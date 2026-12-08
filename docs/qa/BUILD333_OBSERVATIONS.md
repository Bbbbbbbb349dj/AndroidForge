# Build333 — reported seek/resume regression

## User evidence

The supplied screenshot shows `Server ignored nonzero byte range [ERROR_CODE_IO_NETWORK_CONNECTION_FAILED]` while restoring approximately25:00 with unknown duration. This exact message comes from Nuvio's MediaResponseValidation guard, not a confirmed HTTP403/provider block. The user reports the same googleusercontent source plays in CloudStream.

The second screenshot shows a partially occupied landscape viewport; it does not establish whether this is a transient orientation/navigation frame, details screen, or video-surface geometry defect. No unrelated geometry patch is claimed from that image alone.

The actual supplied signed media URL was not fetched: the local workspace's outbound network policy does not allow that host. It is not copied into logs, fixtures or Git. A synthetic local HTTP response is used for focused compatibility checks instead; that does not certify the live link.

## Root cause and change

The interceptor rejected every HTTP200 response to a nonzero byte-range request before Media3 could process it. HTTP servers may legally ignore Range and return a full200 representation. Media3 OkHttpDataSource already supports this case: for200 with a nonzero DataSpec.position, it skips exactly that many bytes before exposing media and subtracts those bytes from the known remaining length. Rejecting it in the validator defeated that compatibility path.

Build333 allows full200 responses for **open-ended** playback requests, without rewriting200 as206 or relabeling body offsets. Nonzero bounded reads (index probes/cache chunks), oversized bounded responses, inconsistent206 Content-Range/length, encoded range bodies, error documents and truncated responses retain their checks. A contradictory Content-Range on a200 response is rejected. The existing range-cache fallback can now retry via the open-ended sequential path instead of being rejected a second time.

A sequential-only server may still require downloading/discarding bytes from the beginning to resume far into a file; this can be slow and bandwidth-heavy. The patch removes the premature fatal rejection, not the server's seeking limitations. Genuine failures/expired links remain possible.

## Focused verification and release status

Only MediaResponseValidationTest and MediaResponseValidationIntegrationTest are selected for the333 release gate, with a narrow source-set filter to avoid unrelated historical test compilation/execution. New actual-Media3 checks use MockWebServer to ignore Range and return200, for both known-length and chunked full responses. The expected result is the exact suffix after the requested offset (not the first bytes or a cached offset mislabel). A200 HTML error at a nonzero resume point must still be rejected before skip. Existing bounded-range, malformed206, document and truncation checks remain in these classes.

These checks and signed333 packaging are pending at source-edit time. Do not infer live-link playback success from code review. Build333 retains build332's accumulated work; see BUILD332_OBSERVATIONS.md for emulator evidence and remaining native-caption/provider limits. Updates keep the pinned Player330 package/key and do not overwrite Enhanced/Recovery.

## Actual gate and delivery result

Release run `48033322590` attempt1 compiled production and focused host-test sources, then failed to fetch Robolectric's native-runtime JAR due to Maven Central HTTP429; no test execution or release success was claimed from that attempt. The same run was retried without bypassing the gate. Attempt2 completed the selected range-validation gate successfully, then assembled and verified the signed ARM64 APK and published build333. The focused-test step succeeded at10:02:05Z according to the Actions job record. No broad suite/benchmark or extra emulator session was launched for this report.

Published source commit: `ae81b3c58374dfab93fd960e778a4ee58fcaf9e8`. Release: https://github.com/Bbbbbbbb349dj/AndroidForge/releases/tag/nuvio-player330-build333-apk . Package/signing identity remains pinned Player330, versionCode333. `docs/releases/player333-delivery.json` contains GitHub asset IDs, sizes, SHA256 digests and URLs. No independent local APK hash or live googleusercontent-source playback is claimed. The half-width screenshot remains a separate unverified issue, not part of the proven range regression correction.
