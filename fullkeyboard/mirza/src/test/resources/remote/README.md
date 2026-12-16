# Test-only files

`TEST-ONLY-p256.pem` is a private key made for the unit tests (`TestRemote.kt`, `MirzaRemoteDocTest`). It signs nothing
a released app takes: a release build accepts only the two keys in `MirzaRemoteDoc.KEYS`, whose private halves are
never in this repository. `vector-settings.json` was signed with it by `fullkeyboard/scripts/sign-remote.py`
(serial 42, variants a/b), so the test proves that the script and the app agree byte for byte.
