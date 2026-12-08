# Kite on TestFlight (private, just for Matteo)

Every time a change is merged into `main`, GitHub builds Kite, signs it with Matteo's Apple
developer account and sends it to TestFlight. It's **internal testing only**: no Apple review, no
public link, nobody else can install it. The sideloading `Kite.ipa` and the AltStore source keep
working as before.

The upload needs five one-time steps that only the account owner can do.

## 1. Register Kite's app ID

<https://developer.apple.com/account/resources/identifiers/add/bundleId>

Choose **App IDs**, then **App**. Description: `Kite`. Bundle ID: **Explicit**, `app.kitemaps.ios`.
Don't tick any capabilities. Continue, then Register.

## 2. Create the app in App Store Connect

<https://appstoreconnect.apple.com/apps>, the **+** button, **New App**.

- Platform: **iOS**
- Name: `Kite Maps` (only shown in App Store Connect; if it's taken, add anything, like `Kite Maps UK`)
- Primary language: English (U.K.)
- Bundle ID: pick `Kite - app.kitemaps.ios`
- SKU: `kite`
- User access: Full Access

## 3. Make an App Store Connect key

<https://appstoreconnect.apple.com/access/integrations/api>

(The first time, click **Request Access** and accept.) Click **+** / **Generate API Key**. Name:
`GitHub`. Access: **Admin** (needed so Apple's signing service can make the certificate).
Click **Download** next to the new key: you get a file called `AuthKey_XXXXXXXXXX.p8`. Apple only
lets you download it once, so keep it somewhere safe and private.

On that page, note two things: the **Issuer ID** (above the list) and the key's **Key ID**.

## 4. Find your Team ID

<https://developer.apple.com/account>, scroll to **Membership details**, copy the **Team ID**
(10 letters and numbers).

## 5. Add four secrets to GitHub

<https://github.com/MatteoFX1/kite-maps/settings/secrets/actions/new>

Add each one with **New repository secret** (name on top, value below):

| Name | Value |
| --- | --- |
| `TESTFLIGHT_KEY_ID` | the Key ID from step 3 |
| `TESTFLIGHT_ISSUER_ID` | the Issuer ID from step 3 |
| `TESTFLIGHT_KEY` | open the `.p8` file in TextEdit and paste everything in it |
| `APPLE_TEAM_ID` | the Team ID from step 4 |

## On the iPhone

1. Install **TestFlight** from the App Store.
2. In App Store Connect open **Kite Maps**, then **TestFlight**, then **Internal Testing**, click
   **+**, make a group called `Me` and add yourself.
3. When a build has finished processing (about 10 to 30 minutes after it uploads), it appears in
   the TestFlight app. Tap **Install**. Later updates show up there too.

The TestFlight Kite has its own ID (`app.kitemaps.ios`), so it can sit next to a sideloaded Kite
(which keeps `app.vela.ios` from the Vela days). They don't share saved places.

TestFlight builds last 90 days; each merge makes a fresh one. To send a build without merging,
go to **Actions > Build iPhone app > Run workflow** and pick a branch.
