# Open limitations — overall task incomplete

- All36 requirements apply. Most overhaul phases are not implemented yet; see manifest.
- No physical MotoG85, emulator, Android SDK or JVM in this local sandbox.
  CI can compile/run host tests; hardware/codec/thermal measurements require a device.
- Internet from sandbox is restricted to GitHub/npm/PyPI hosts; provider fixtures must
  be local/controlled, not random live streaming sites. CI logs/artifact redirects may
  require runner-side recovery through API checks.
- Existing v1.31 has66host failures; must distinguish current-contract changes from
  actual regressions without hiding either. No before/after latency figures exist.
- Do not claim deferred MKV Cues, parallel media downloading, automatic conversion,
  full engine removal or adaptive controls until real code/API/fixture evidence exists.
