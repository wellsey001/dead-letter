<p align="center">
  <img src="docs/icon.png" width="112" alt="Dead Letter icon: a dead envelope with crosses for eyes and a knife through it">
</p>

<h1 align="center">Dead Letter</h1>

<p align="center">Finds every newsletter in your Gmail, gets you off the list and bins the lot. A Cleanfox alternative that keeps your mail to yourself.</p>

## What it does

- Lists everyone who sends you newsletters and promotions, with how many, how big and whether you ever open them
- Unsubscribes from one or hundreds at once
- Deletes them in bulk: all, only old ones, or only unread ones
- Spots senders that keep emailing after you've unsubscribed
- Blocks an address, binning anything new from it every few hours
- Warns about dodgy senders and never contacts them, as unsubscribing from real spam only tells them you're there

## Set up

1. Install **DeadLetter.apk** from the latest release.
2. Make an [app password](https://myaccount.google.com/apppasswords) in your Google account (needs 2-Step Verification).
3. Paste it in with your Gmail address.

## What's safe from deleting

- Starred emails, and any you've put a label on (you can change this in settings)
- Emails with no unsubscribe link that Gmail doesn't file under Promotions, which covers most receipts and order updates
- Everything, for 30 days: deleted emails go to Gmail's bin

## Privacy

Your phone talks straight to Gmail. There's no server, no tracking and no ads. The app reads email headers (sender, subject, date, unsubscribe link), never the contents. The app password is encrypted with a key held by the phone.

Unsubscribing contacts the sender, either with the standard one-click request or a short email from your address.

## Building

Every push to `main` builds a signed APK and publishes it as a release. Add two secrets under **Settings → Secrets and variables → Actions**: `SIGNING_KEYSTORE_BASE64` and `SIGNING_PASSWORD`.
