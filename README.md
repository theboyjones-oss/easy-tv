# NikiTV

A dead-simple live TV app for the Nvidia Shield / Android TV. It logs into an Xtream Codes IPTV
account but only shows the UK Freeview / Freely channels, numbered as on Freeview.

**Download (always the newest build):**
https://github.com/theboyjones-oss/easy-tv/releases/latest/download/NikiTV.apk

## Home screen
Two big tiles: **Live TV** (opens channel 1) and **Movies** (every film in the account, newest first). BACK on the home screen closes the app; BACK in Live TV or Movies returns home.

## Using Live TV
- Opens straight into the last channel watched, full screen.
- **▲ / ▼** change channel (CH+/CH- work too).
- **OK** or **BACK** shows the channel list with what's on now. **OK** watches the highlighted channel.
- **◀ / ▶** show what's on now and next.

## Setup (hidden)
Runs automatically the first time. Later: open the channel list, then **hold OK for 3 seconds**
(or press **◀ five times**). Enter the server, username and password, then check which stream each
channel uses: OK on a row steps through the other matches, then "hidden", then back to automatic.
"Stream type" switches between TS and HLS if a provider's streams won't play.

## Signing
Repository secrets `ETV_KEYSTORE_B64` and `ETV_KS_PASS` make every build install over the last one.
