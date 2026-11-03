# Contributing

## Repository policy

The Flutter package keeps source and generated output separate:

Tracked files:

- Dart sources under `lib/` and tests under `test/`.
- Native plugin sources, manifests, Gradle/build configuration, Podspecs, and
  `Package.swift` files.
- The example host project and its checked-in source files.
- Documentation, the changelog, CI configuration, license, and package metadata.

Generated or machine-local files that must not be tracked:

- `pubspec.lock` in the package and in `example/`.
- `.dart_tool/`, `build/`, coverage output, Flutter plugin dependency metadata,
  and generated public API documentation.
- Generated plugin registrants for Android, iOS, macOS, Linux, Windows, and Web.
- CocoaPods `Pods/`, `.symlinks/`, `Podfile.lock`, generated `Podfile` files,
  and Flutter ephemeral platform configuration.
- IDE metadata, logs, local SDK paths, Gradle wrapper binaries/scripts, signing
  files, and native compiler output.

The root `.gitignore` enforces these rules, and CI rejects tracked generated
files.

## Documentation

- `lib/` is the source of truth for the public API.
- Update both `README.md` and `README.zh-CN.md` when a public method, model, or
  enum changes.
- Add user-visible changes to `CHANGELOG.md`.
- Keep examples runnable with the minimum Flutter and Dart versions declared in
  `pubspec.yaml`.

The documentation contract test verifies that every public facade method, model
type, enum, and conversion helper is present in both READMEs.

## Validation

Run the same checks as CI:

```sh
flutter pub get
(cd example && flutter pub get)
dart format --output=none --set-exit-if-changed \
  lib test example/lib example/test example/integration_test
flutter analyze
(cd example && flutter analyze)
flutter test --no-pub
(cd example && flutter test --no-pub)
dart doc --validate-links
dart pub publish --dry-run
```
