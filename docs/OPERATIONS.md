# SimFone MDM: operations

## Setting up a phone

The App Toolbox does this over USB: it installs the APK, makes the app Device Owner and hands it a one-time code from
Odoo. The phone makes its own keys; nothing secret is typed or copied.

By hand, with a code from Odoo:

```bash
adb install simfone-mdm.apk
adb shell dpm set-device-owner com.simfone.mdm/.AdminReceiver
adb shell am broadcast -n com.simfone.mdm/.receiver.JoinReceiver --es code <code>
adb shell am broadcast -n com.simfone.mdm/.receiver.JoinReceiver --es do status
```

| Answer | Meaning |
|---|---|
| `joining` | Working on it, at most about 45 seconds |
| `joined <number>` | Done |
| `failed not_owner` | `dpm set-device-owner` hasn't been run |
| `failed bad_code` | The code is wrong, used or older than 10 minutes |
| `failed wrong_phone` | The code was made for another phone |
| `failed too_many_tries` | Wait 10 minutes |
| `failed network` | The phone can't reach the server. A filter that inspects HTTPS must let `simfone.org` through |

Joining again with a new code is always possible. Until the server accepts it, the phone keeps its old identity.

## The screen on the phone

Open **SimFone MDM**, or dial `*#*#7463#*#*` where the dialer supports it. It shows the phone's number, the last check-in
and any rule that couldn't be applied, and has **Sync now**. Seeing it gives no rights.

## Removing SimFone MDM without erasing the phone

| Situation | How |
|---|---|
| Phone is online | Sign a `release` command with `tools/mdm-keys` and paste it into Odoo |
| Phone is offline | On the phone: **Remove SimFone MDM**. Read the number to the key holder, who makes the 10-digit code with `tools/mdm-keys` |
| Never joined, no rules | **Remove SimFone MDM** on the phone, no code needed |

It undoes every rule, brings back hidden and removed preinstalled apps, gives up Device Owner, deletes the phone's keys and
asks the user to uninstall the app. No app or data is deleted. If the phone restarts halfway, it finishes on the next start.

**Preinstalled apps that the App Toolbox turned off** (`pm disable-user`) **stay off**: a Device Owner can't turn them on.
The question before the release lists them. Turn them on in Settings, or over USB with `adb shell pm enable <package>`.

**Unlock for 15 min** lifts the restrictions and frees Settings for a moment, with a code of its own. A restart ends it. Safe mode, factory
reset, USB debugging and `no_control_apps` ("force stop") stay as the rules want them: with those, the user could stop the
app for good. Hidden and suspended apps stay that way too.

After 5 wrong codes there is a wait of 5 minutes, then 10, 20 … up to 24 hours. It only counts while the phone is on.

## USB debugging for a change window

When the rules forbid USB debugging, Odoo can allow it until a certain time (`debugging_until`). The phone counts at most
24 hours from when it hears about it, and forbids debugging again by itself, also without a connection or after a restart.
It doesn't turn debugging on: that is done in Developer options.

## What keeps the phone locked

- Android itself stores the rules; they hold even when the app isn't running.
- They are applied again at every start and after every app update, from an encrypted copy on the phone.
- An empty rule set, or one that drops half of the restrictions or apps at once, is refused and shown in Odoo, unless staff
  loosened the rules on purpose or service is resumed after a suspension.
- **Fixed, whatever Odoo sends:** the app can't be uninstalled, safe mode and factory reset are blocked, and the app itself,
  Android's core (`CorePackages`), the built-in and current dialer, the current home screen and the current keyboard are
  never hidden, suspended or removed. Only `lock_settings` can suspend Settings.
- A `location` command lifts `no_share_location` while it runs.
- Rules that switch Wi-Fi off wait until a check-in worked and the phone also has a mobile (or other) connection.
- A signed command can't be used twice, and expires by server time, not by the phone's clock. A server time later
  than the end of the server's own certificate is refused.

## When something is wrong

| What Odoo or the phone shows | Meaning |
|---|---|
| `rules: empty_rules`, `too_many_…` | The new rules were refused (see above); the old ones are in force |
| `rules: bad_rules` | The rules don't follow the API |
| `no_… not_supported` | This Android version doesn't have that restriction |
| `… bad_name` | The phone can't read this name. It skipped it and applied the rest |
| `app:… hide_refused`, `suspend_refused`, `remove_refused` | The phone needs this app (see above) |
| `wifi no_other_network` | The rules want Wi-Fi off, but the phone has no other connection. Tried at every check-in |
| Last check-in failed: `bad_time` | The server's clock is wrong, or it isn't our server any more |
| Command `wipe` `failed not_possible` | Android didn't erase the phone within a minute. Factory reset is blocked again |
| `app:… other_certificate` | The app on the phone or the file is signed with another key |
| `app:… wrong_hash`, `wrong_size` | The download isn't the file Odoo promised |
| `app:… network`, `no_space` | Tried again after 10 minutes, then 20, 40 … |
| Command `failed interrupted` | The app stopped halfway. It is not repeated by itself |
| Command `failed no_location` | No GPS position in time, usually indoors |

`fetch_logs` gets the app's own log. It holds no numbers, places, app settings or codes.

## Updating the app

Sign an `update_mdm` command with `tools/mdm-keys`. The phone checks the size, hash, package, version and signing key. The
command's one-time number is only used up when the checked file is ready, so a broken download can be tried again.

Android refuses a `testOnly` APK here, so a debug build must be made without that mark to test this.

## Certificates

The app trusts only Let's Encrypt's roots: ISRG Root X1, X2, YE and YR. **Before simfone.org gets a certificate from
anywhere else, every phone needs an update first.**
