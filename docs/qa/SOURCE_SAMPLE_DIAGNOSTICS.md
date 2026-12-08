# Supplied download source — bounded diagnostics

No plaintext URL, token, redirect URL, response body or media payload is retained here. The sample was handed to isolated Actions runners through per-run CMS encryption. Each runner generated its own ephemeral private key and removed it at completion. Only the public recipient certificate and ciphertext passed through check records/dispatch inputs. No APK build or signing operation ran for these diagnostics. Existing build336 remains the delivered application.

## Observed, not assumed

- The source reported an869,024,034-byte Matroska video.
- A32MiB initial streaming sample completed in2.25s on the diagnostic runner. Two smaller follow-ups completed too. These are runner-network observations, not the user's connection speed or a full episode download.
- Initial and nonzero1MiB range requests returned HTTP206 with correct starts, ends and total size. The repeated initial-range hash remained stable across the sampled requests.
- Actual middle-file range434,512,017–434,577,552 and end-file range868,958,498–869,024,033 both returned correct206 responses and65,536 bytes in the final run.
- A nonzero range after60s idle also succeeded; this does not establish a longer expiry lifetime or that the source can never expire.
- The source provided neither ETag nor Last-Modified on the observed HEAD/full/ranged responses.
- One follow-up HEAD timed out at15s; its later GET range succeeded after about9.4s to first headers. A subsequent HEAD succeeded. This is intermittent latency, not proof of the Android stall or a reason to treat every HEAD timeout as an invalid link. Later-range diagnostics were corrected to obtain total size from Content-Range if HEAD times out.

Full payload-free results and run IDs are in `SOURCE_SAMPLE_DIAGNOSTICS.json`. Four focused diagnostic-helper tests passed: range metadata handling, no error-body leakage, no token leakage through exception messages, and rejecting private-address targets before connection.

## App-side implication requiring reproduction

AndroidDownloadTransfer currently sends a nonzero resume Range only when a saved response validator is available. Without one, it requests the complete response and verifies the existing prefix before appending, intentionally preserving partial bytes rather than mixing unverified content. It does not publish growing saved-byte progress during that replay. This supplied source has exactly the missing-validator condition, so recovery after an interruption can appear frozen while old bytes are reread/compared. That behavior is confirmed by code inspection and source response properties, not by an actual long Android stall reproduction. Do not silently remove partial verification or claim that ordinary206 support establishes unchanged file identity.

The remaining key discriminator is whether the user's stall starts after retry/pause/network loss or during uninterrupted foreground transfer, plus its approximate downloaded-MB/percentage. Android lifecycle, storage and queued-job ownership still need separate reproduction if it occurs only after screen-off/background operation. No additional APK or claim that this exact stall is solved is justified by these HTTP probes alone.
