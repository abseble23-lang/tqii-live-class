# আলাপন (Alapon) — private meetings

Personal meeting app (not part of TQII). Up to 6 people per meeting; only people who get the
**meeting number + password** can join.

- Video call, audio-only call, chat with files/photos, screen share, background blur/replace
- Host panel: create meetings (number + password generated), share invite, lock, end, remove people, mute
- Admin: add hosts who may create meetings

## Parts
- `android/` — Android app (Kotlin, Jetpack Compose, WebRTC phone-to-phone, ML Kit backgrounds)
- `backend/api.sql` — all server rules (Postgres schema `alapon`, separate from the TQII tables)
- `backend/functions/alapon/` — Supabase edge function `alapon` (API + TURN relay + uploads + download link)
- `tools/e2e.mjs` — automatic backend check run by CI

## Download
Latest APK (always the newest): https://zbyzvzutudyxhecuytzo.supabase.co/functions/v1/alapon?download

Every push that touches `alapon/` builds a signed APK with GitHub Actions (`.github/workflows/alapon.yml`)
and publishes it as release `alapon-v1.0.N`. Build + backend reports are written to the `alapon-ci` branch.
