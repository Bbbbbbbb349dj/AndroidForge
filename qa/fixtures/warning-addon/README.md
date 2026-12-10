# Warning lifecycle input fixture (not a production addon)

For isolated Actions emulators running `qa/exploratory_fixture.py serve` only.
All video, audio, captions and artwork are generated synthetic fixtures. The IMDb
identifier is borrowed solely to exercise the app’s existing, real parental-guide
network lookup, not to represent or stream that film. No warning response is stubbed.
Availability of the public parental-guide API remains an explicit test dependency.

The JSON is a static addon input, installable through the unmodified app’s existing
addon URL interface. This allows the exact same input in the original signed release
and the repair candidate without a repository hook, debugger injection, new app control
or modification to warning eligibility. Use only with disposable guest profiles.
