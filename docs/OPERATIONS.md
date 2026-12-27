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

**Unlock for 15 min** lifts the rules for a moment, with a code of its own. A restart ends it. Safe mode and factory reset
stay blocked meanwhile.

After 5 wrong codes there is a wait of 5 minutes, then 10, 20 … up to 24 hours. It only counts while the phone is on.

## What keeps the phone locked

- Android itself stores the rules; they hold even when the app isn't running.
- They are applied again at every start and after every app update, from an encrypted copy on the phone.
- An empty rule set, or one that drops half of the restrictions or apps at once, is refused and shown in Odoo, unless staff
  loosened the rules on purpose or service is resumed after a suspension.
- **Fixed, whatever Odoo sends:** the app can't be uninstalled, safe mode and factory reset are blocked, and the app itself
  and the current dialer are never hidden, suspended or removed.
- A signed command can't be used twice, and expires by server time, not by the phone's clock.

## When something is wrong

| What Odoo or the phone shows | Meaning |
|---|---|
| `rules: empty_rules`, `too_many_…` | The new rules were refused (see above); the old ones are in force |
| `rules: bad_rules` | The rules don't follow the API |
| `restriction:… not_supported` | This Android version doesn't have it |
| `app:… other_certificate` | The app on the phone or the file is signed with another key |
| `app:… wrong_hash`, `wrong_size` | The download isn't the file Odoo promised |
| `app:… network`, `no_space` | Tried again after 10 minutes, then 20, 40 … |
| Command `failed interrupted` | The app stopped halfway. It is not repeated by itself |
| Command `failed no_location` | No GPS position in time, usually indoors |

`fetch_logs` gets the app's own log. It holds no numbers, places, app settings or codes.

## Updating the app

Sign an `update_mdm` command with `tools/mdm-keys`. The phone checks the size, hash, package, version and signing key. The
command's one-time number is only used up when the checked file is ready, so a broken download can be tried again.

## Certificates

The app trusts only ISRG Root X1 and X2 (Let's Encrypt). **Before simfone.org gets a certificate from anywhere else, every
phone needs an update first.** This includes Let's Encrypt's own newer roots (Root YE, Root YR): they work today because
the server also sends the older root's signature for them. Add them to the app before that ends.
