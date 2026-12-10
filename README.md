# karchiver-tools

Modular Android companion tools embedded in [KArchiver](https://github.com/sysrv64/KArchiver).

## Modules

- **`karchiver-text`** (`com.kerneldroid.karchiver.text`): Offline Jetpack Compose (Material 3 Expressive) text editor and viewer with syntax highlighting, Markdown/JSON preview, BOM/encoding handling, search, undo/redo, and save-back hooks for files inside archives.

## Building & Testing Standalone

Prerequisites: JDK 17, Android SDK (`compileSdk 37.2`, `build-tools 37.0.0`), Python 3.

```bash
# Run Python hygiene, localization parity, and DevOps config checks
python3 -m unittest discover -s tests -p "test_*.py" -v

# Run unit tests, Android Lint, and build debug/release AARs
./gradlew :karchiver-text:testDebugUnitTest :karchiver-text:lintDebug :karchiver-text:assembleDebug :karchiver-text:assembleRelease
```

## Integration with KArchiver

`KArchiver/settings.gradle.kts` includes `:karchiver-text` from `karchiver-tools/karchiver-text` (or `../karchiver-tools/karchiver-text`). Keep dependency aliases in `gradle/libs.versions.toml` aligned with `KArchiver/gradle/libs.versions.toml`.
