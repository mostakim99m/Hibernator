# Hibernator

Stop background apps in one tap to save battery and memory — with Accessibility, Shizuku or root.

<p align="center"><img src="docs/screenshot.png" alt="Hibernator" width="560"></p>

## Features

- One tap force-stops every app on your hibernate list that is running; also from a Quick Settings tile and a home-screen shortcut.
- Running apps are grouped, and playing or paused media can be skipped so music keeps going.
- Add apps once and they stay on the list; add whole groups at once, or new apps automatically.
- Automatic hibernation (Shizuku or root) about 5 minutes after the screen turns off.
- Optional progress screen while hibernating; per-app "never stop" list.
- Dark design, no internet permission.

## Modes

| Mode | Needs | Automatic hibernation |
| --- | --- | --- |
| Accessibility | Only the permission; the screen must be on | No |
| Shizuku | Shizuku running (on non-rooted phones it must be started again after a restart) | Yes |
| Root | A rooted phone | Yes |

On Android 13 and newer, if the Accessibility switch is grey: App info › ⋮ › **Allow restricted settings**.

## Install

1. Download the latest `Hibernator-x.y.z.apk` from **[Releases](https://github.com/mostakim99m/Hibernator/releases/latest)**.
2. Open it on your phone and allow *Install unknown apps* when asked. New versions install over the old one.

Requires Android 8.0 or newer.

## Known limits

- System apps are hidden at first; **Show system apps** in Settings lists the ones that can be opened. Keyboards, launchers, the phone app and similar cannot be added — they are shown in their own group with the reason.
- In Accessibility mode, what is running comes from an unpublished Android API (`getUidImportance`) and needs Usage access (Android 10+). Where that API does not work, the last use is taken as a guess.
- A hibernated app usually shows no notifications or alarms until it is opened again.

## Building

Every push to `main` builds the signed APK with GitHub Actions and publishes it under Releases (the last 5 are kept). To build manually: **Actions › Build APK › Run workflow**. Bump `versionName` in `app/build.gradle.kts` for a new version.

The signing key comes from the repository secrets `SIGNING_KEYSTORE_BASE64`, `SIGNING_STORE_PASSWORD`, `SIGNING_KEY_ALIAS` and `SIGNING_KEY_PASSWORD`.

You can also upload a `.zip` of the updated project to the repo root (**Add file › Upload files**): it is unpacked into the repo, built and released automatically.

---

Developed by **Mostakim Alam**
