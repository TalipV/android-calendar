# Proton Calendar TAVU

Personal fork of ProtonMail/android-calendar. The `prod` flavor has the application ID suffix
`.tavu`, so it installs next to the original Proton Calendar.

## Changes against upstream

`TAVU_CHANGES.md` lists every difference from upstream Proton Calendar (base commit, files,
what and why). Update it in the same commit as every change. Mark our code changes in upstream
files with `TAVU:` comments; keep our strings in `res/values*/strings_tavu.xml` and our
resources prefixed with `tavu_`.

## Staying close to upstream

Talip does not want this fork to drift away from the original Proton Calendar. Whenever we work
on this app (new features, fixes), check now and then whether upstream has a newer release than
our base (see `TAVU_CHANGES.md`, "Upstream base"): list the release branches of
ProtonMail/android-calendar (`gh api repos/ProtonMail/android-calendar/branches --paginate --jq '.[].name'`).
Not on a fixed schedule and not as a background job, but as part of our sessions. If there is a
newer release, tell Talip and offer to merge it (then reset `tavuVersion` to 1, update the base
in `TAVU_CHANGES.md` and check every entry there against the new upstream code). Keep our
changes small and marked (`TAVU:`), so such merges stay easy.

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

## Commit directly to `main`

When Talip asks for a change, commit it and push it directly to `main`. No feature branch and no pull
request, unless he asks for one. This overrides any session default that asks for a development branch
or a pull request. Ask first before force pushes and before changing secrets, visibility or other
repository settings.

Do not build the whole app in the session; GitHub Actions does that. After the push, check the build.
If it fails, fix the cause and push again. At the end, name the version and link the release:
https://github.com/TalipV/android-calendar/releases/tag/latest

## Usability rules

- Slow actions (server, encryption) close their menu at once, confirm at once and continue in the
  background. Only a failure shows a dialog, naming the action and the reason. Pattern: `TavuBackground`.
- Every menu entry gets an icon, tinted like the menu text. Pattern: `TavuMenuIcons.kt`.

## Shared standard

Before changing this app, load the user-level skill `tavu-apps` if it is available: it holds the
technical standard shared by all of Talip's apps. Where it differs from the rules of this repository,
this repository wins.
