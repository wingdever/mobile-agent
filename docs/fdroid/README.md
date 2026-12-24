# Releasing on F-Droid

F-Droid builds each tagged release from GitHub and signs it with its own key. Version numbers come from `app/build.gradle.kts`; GitHub Actions and F-Droid both build from that single source, and the tag is `v<versionName>`.

## Build contract

- A clean checkout must build with `./gradlew assembleRelease` with no network downloads and no files outside the repo. Web libraries are committed in `app/src/main/assets/web/vendor`.
- Only free dependencies: no Google Play services, Firebase or trackers. `dependenciesInfo` is disabled so the APK contains no Google-encrypted dependency list.
- `versionCode` increases with each release, `versionName` matches the `v*` tag, and builds do not depend on environment-injected version variables.

## A release

1. Bump `versionCode` and `versionName` in `app/build.gradle.kts`.
2. Add `fastlane/metadata/android/{en-US,zh-CN}/changelogs/<versionCode>.txt`.
3. Update `docs/fdroid/com.wing.mobileagent.yml` with the new `Builds`, `CurrentVersion` and `CurrentVersionCode`; adjust `AntiFeatures` if the app's network behaviour changes.
4. Commit, tag `v<versionName>`, push to GitHub (with the tag).

F-Droid notices the new tag (`UpdateCheckMode: Tags`) and builds it.

## Store metadata

Texts, changelogs and screenshots live in `fastlane/metadata/android` for `en-US` and `zh-CN`. `NonFreeNet` is declared because chat and web search use third-party model and search APIs chosen by the user.

## First submission

1. Fork https://gitlab.com/fdroid/fdroiddata.
2. Copy `docs/fdroid/com.wing.mobileagent.yml` to `metadata/com.wing.mobileagent.yml`.
3. Check it: `fdroid readmeta`, `fdroid lint com.wing.mobileagent`,
   `fdroid build -v -l com.wing.mobileagent`.
4. Open a merge request.
