# Releasing

Releases are signed APKs on GitHub Releases, built by `.github/workflows/release.yml` when a
`v*` tag is pushed. CI (`ci.yml`) builds an unsigned release APK on every push and PR and runs
`scripts/check-release.sh` on it.

## One-time: the signing key

Every release must be signed with the **same key**, or Android refuses to update the app
and users have to uninstall it (which loses their saved level and calibration). Lose the key
and that's what happens to everyone. So:

1. Create it, outside the repo:

   ```sh
   keytool -genkeypair -v -keystore ~/keys/earc-volume-release.jks \
     -alias earc-volume -keyalg RSA -keysize 4096 -validity 10000
   ```

2. Back up the `.jks` file and both passwords somewhere that isn't this machine, such as a
   password manager. Never commit it: `.gitignore` covers `*.jks`, `*.keystore` and
   `keystore.properties`.

   The current key (created 2026-12-04, RSA 4096, alias `earc-volume`) has this cert
   SHA-256. CI's "Check signature" step must print the same:
   `6a5f0447579802b90c74cd8f91fc386895b53c98aa55aa33575522678f573c56`.

3. Add the GitHub repository secrets (Settings → Secrets and variables → Actions):

   | Secret | Value |
   |---|---|
   | `EARC_KEYSTORE_BASE64` | `base64 -w0 ~/keys/earc-volume-release.jks` |
   | `EARC_KEYSTORE_PASSWORD` | keystore password |
   | `EARC_KEY_ALIAS` | `earc-volume` |
   | `EARC_KEY_PASSWORD` | key password |

4. Optional, for signed builds locally: create `keystore.properties` in the repo root:

   ```properties
   storeFile=/home/you/keys/earc-volume-release.jks
   storePassword=...
   keyAlias=earc-volume
   keyPassword=...
   ```

   The same values can come from the `EARC_KEYSTORE`, `EARC_KEYSTORE_PASSWORD`,
   `EARC_KEY_ALIAS` and `EARC_KEY_PASSWORD` environment variables, which win over the file.

Note: the debug builds used during development are signed with the Android debug key. A
release APK can't update a debug install. Uninstall first (this resets the saved level and
calibration).

## Each release

1. Bump `versionCode` (+1) and `versionName` in `app/build.gradle.kts`.
2. Re-run the wake and power-cycle tests ([TEST_PLAN](research/TEST_PLAN.md) U6/U7/U9) on that build.
3. Write the release notes (see below) before tagging.
4. Commit, then tag and push:

   ```sh
   git tag v0.1.0 && git push origin v0.1.0
   ```

5. The workflow checks that the tag matches `versionName`, runs the unit tests, builds and
   signs the APK, verifies the signature and `check-release.sh`, and publishes a
   **pre-release** with the APK and its SHA-256. Replace its generated notes with yours
   (`gh release edit <tag> --notes-file <file>`), and untick pre-release once it
   has been tested on more than one TV.

To try the pipeline without a real release, push a release candidate tag such as
`v0.1.0-rc1` (`v<versionName>-rcN`, no version bump needed). It builds and publishes the
same way, and gets release notes like any release. Check the signing cert SHA-256
in the "Check signature" step log. Delete rcs once they've served their purpose:
`gh release delete v0.1.0-rc1 --cleanup-tag`.

### Release notes

Every release gets proper, hand-written release notes, release candidates included.
GitHub's generated notes are only a "Full Changelog" link, and a commit log isn't notes.
Write them for someone with the TV and an amplifier, not for a developer:

- **Summary:** one or two sentences: what this release is and who should update.
- **New:** features, in user terms (what you see, where to find it).
- **Changed and fixed:** behaviour that's different, and bugs fixed, with what the
  user would have noticed.
- **After updating:** anything to check or redo: a setting that moved, a permission to
  grant again, a test to re-run. Say so if there's nothing.
- **Known issues:** what's still wrong or untested, with workarounds.
- **Tested on:** the TVs, Android versions and amplifiers this build ran on, and for how
  long (nights, power cycles).
- **Install:** the APK name, its SHA-256 (also in the `.sha256` asset), and that it
  updates an earlier release in place, settings kept, since the signing key is the same.

Compare against the previous release (`git log <prev-tag>..<tag>`) so nothing is missed.
