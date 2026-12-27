## Documentation

When a change is user-visible (new feature, changed behaviour or defaults,
removed functionality), update the documentation below as appropriate — a
light touch in each place is enough; there is no need to describe the same
change in detail everywhere.

*   `README.md` — the project overview and feature list. Amend the relevant
    feature bullet (or add one) when a feature is added or changed.
*   `fastlane/metadata/android/en-US/full_description.txt` — the store
    listing's long description. Keep its feature list in step with the
    README, in the same store-listing style.
*   `fastlane/metadata/android/en-US/short_description.txt` and
    `title.txt` — only if the app's overall pitch or name changes; leave
    them alone for individual features.
*   `fastlane/metadata/android/en-US/changelogs/<versionCode>.txt` — the
    release notes for the current `versionCode` from `app/build.gradle`
    (not the `versionName`). Add a plain-text bullet, newest first, wrapped
    at about 77 columns with continuation lines indented by two spaces,
    noting what the user can now do (including important defaults, e.g.
    on/off by default). Do not bump the version or create a new changelog
    file unless asked.
