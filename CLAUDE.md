# Proton Calendar TAVU

Personal fork of ProtonMail/android-calendar. The `prod` flavor has the application ID suffix
`.tavu`, so it installs next to the original Proton Calendar.

## Changes against upstream

`TAVU_CHANGES.md` lists every difference from upstream Proton Calendar (base commit, files,
what and why). Update it in the same commit as every change. Mark our code changes in upstream
files with `TAVU:` comments; keep our strings in `res/values*/strings_tavu.xml` and our
resources prefixed with `tavu_`.

## Versioning

- `Config.versionName` in `app/build.gradle.kts` is the upstream Proton version. Never change it
  by hand; it changes only when a new upstream release is merged.
- `Config.tavuVersion` is our own counter. The app shows `<upstream>.<tavuVersion>`, e.g. `2.34.2.1`.
  Raise it by 1 with every push to `main` that changes the app. Reset it to 1 when a new upstream
  release is merged.
- Proton's API, the user agent and the iCal PRODID get only the upstream version
  (`BuildConfig.UPSTREAM_VERSION_NAME`), because Proton knows no other versions.
- `versionCode` is `upstream versionCode * 1000 + CI run number` (set by CI). Do not maintain it.

## Builds

`.github/workflows/build.yml` builds `prodRelease` on every push and PR. Pushes to `main` refresh
the rolling `latest` prerelease. Release builds are signed with the keystore from the repository
secrets (`ANDROID_KEYSTORE_B64`, `ANDROID_KEYSTORE_PASSWORD`, `ANDROID_KEY_ALIAS`,
`ANDROID_KEY_PASSWORD`); a build of `main` without them fails.

## Git

The working copy is owned by another Windows account; pass
`-c safe.directory=C:/Users/talip/source/repos/android-calendar` to git.
Line endings in the working tree are CRLF.
