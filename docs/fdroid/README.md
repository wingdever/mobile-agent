# Releasing on F-Droid

F-Droid builds the app from a git tag on GitHub and signs it with its own key.

## A release

1. Bump `versionCode` and `versionName` in `app/build.gradle.kts`.
2. Add `fastlane/metadata/android/{en-US,zh-CN}/changelogs/<versionCode>.txt`.
3. Commit, tag `v<versionName>`, push to GitHub (with the tag).

F-Droid notices the new tag (`UpdateCheckMode: Tags`) and builds it.

## First submission

1. Fork https://gitlab.com/fdroid/fdroiddata.
2. Copy `com.wing.mobileagent.yml` from here to `metadata/`.
3. Check it: `fdroid readmeta`, `fdroid lint com.wing.mobileagent`,
   `fdroid build -v -l com.wing.mobileagent`.
4. Open a merge request.

## Rules for the build

- A clean checkout must build with `./gradlew assembleRelease`: no network
  downloads, no files outside the repo. Web libraries are committed in
  `app/src/main/assets/web/vendor` (see its README).
- Only free dependencies: no Google Play services, Firebase or trackers.
- Store texts and images live in `fastlane/metadata/android`.
