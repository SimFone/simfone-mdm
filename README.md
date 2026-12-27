# SimFone MDM

The phone side of SimFone's device management: a small Android Device Owner app for keypad phones
(Android 7.0+, API 24). It talks to the Odoo addon `simfone_mdm` and nothing else.

Built on [Headwind MDM](https://github.com/h-mdm/hmdm-android) (Apache-2.0, see `LICENSE` and `NOTICE`).
Version 2 no longer uses the Headwind server or any of its connection code.

- **What it does:** checks in about every 15 minutes, applies rules, installs and removes apps, runs a few commands
  (locate, restart, erase, files). It has no launcher, no push service and no permanent service.
- **No answer from the server ever loosens a rule.**
- **It can be removed without erasing the phone**, even without a server.
- **Odoo can't release a phone.** That needs a command signed with the owner's offline key, or an offline code.
- No libraries: only Android's own.

The contract with Odoo is `docs/mdm-api.md` in the `mdm-installer` repository. Change it there first.

## Build

Needs JDK 17 and the Android SDK (platform 34).

```bash
./gradlew :app:testDebugUnitTest :app:lintDebug :app:assembleDebug
```

A release needs the public halves of the owner's two offline keys (made with mdm-installer's `tools/mdm-keys`):

```bash
./gradlew :app:assembleRelease -PSIMFONE_COMMAND_PUBKEY=... -PSIMFONE_SEAL_PUBKEY=...
```

`checkReleaseConfig` runs first and **fails the build** when the app would allow plain HTTP, other certificates than ISRG
Root X1, X2, YE and YR, debugging or a test server, or when a key is missing or one of the published test keys.

The APK is signed when `SIMFONE_KEYSTORE`, `SIMFONE_KEYSTORE_PASSWORD`, `SIMFONE_KEY_ALIAS` and `SIMFONE_KEY_PASSWORD` are
in `~/.gradle/gradle.properties` on the owner's PC, otherwise unsigned. GitHub Actions only tests and builds an unsigned
APK. **Keep the signing key in two or more places:** without it no phone can ever be updated.

`versionCode` must grow with every release; phones refuse anything else.

## Test without Odoo

`tools/fake_server.py` stands in for Odoo on this PC, over USB. Debug builds only.

```bash
python tools/fake_server.py
```
```bash
adb reverse tcp:8300 tcp:8300
adb install -t app/build/outputs/apk/debug/app-debug.apk
adb shell dpm set-device-owner com.simfone.mdm/.AdminReceiver
adb shell am broadcast -n com.simfone.mdm/.receiver.JoinReceiver --es code any-test-code-of-20-characters
adb shell am broadcast -n com.simfone.mdm/.receiver.JoinReceiver --es do status
```

To use a real test Odoo instead, add `--es server http://127.0.0.1:<port>` to the first broadcast. Debug builds use the
published test keys, are marked `testOnly` (so `adb shell dpm remove-active-admin com.simfone.mdm/.AdminReceiver` works)
and refuse to erase anything but an emulator.

The release's certificate rules are tested on a phone with internet, without being Device Owner:

```bash
./gradlew -PcertificateTest -PSIMFONE_COMMAND_PUBKEY=... -PSIMFONE_SEAL_PUBKEY=... :app:assembleRelease :app:assembleReleaseAndroidTest
adb install app/build/outputs/apk/release/app-release.apk
adb install -t app/build/outputs/apk/androidTest/release/app-release-androidTest.apk
adb shell am instrument -w com.simfone.mdm.test/com.simfone.mdm.CertificateTest
```

`-PcertificateTest` signs with the debug key. Never hand out that APK.

## Where things are

| Path | What |
|---|---|
| `odoo/` | Server connection: `Http`, `Api` (sign-in), `Joiner`, `CheckIn`, `Commands`, `AppsPass` (installs) |
| `odoo/StrictJson`, `Rules`, `SignedCommand`, `Seal` | Checking everything that arrives |
| `odoo/CommandStore`, `Nonces` | So that nothing runs twice |
| `policy/PolicyEnforcer` | Applies rules |
| `policy/Lifts`, `security/DebugWindow` | The fixed rules, and what is lifted for a while and by what |
| `policy/CorePackages`, `Untouchable` | Apps that are never hidden, suspended or removed |
| `policy/PolicyLedger` | What was applied, so it can be undone |
| `policy/ConfigSanity` | Refuses a rule set that opens the phone by mistake |
| `policy/ReleaseManager` | Hands the phone back |
| `security/` | Keys, offline codes, and time that the user can't change |
| `receiver/TickReceiver` | The alarm for check-ins |
| `ui/StatusActivity` | The only screen; also opens with `*#*#7463#*#*` |

See `docs/OPERATIONS.md` for daily use.
