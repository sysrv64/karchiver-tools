# karchiver-tools

Modular Android companion tools embedded in [KArchiver](https://github.com/sysrv64/KArchiver).

## Modules

- **`karchiver-text`** (`com.kerneldroid.karchiver.text`): Offline Jetpack Compose (Material 3 Expressive) text editor and viewer with bounded syntax highlighting and preview rendering, Markdown/JSON preview with harmonized status notifications, BOM/encoding handling, search/replace, edge selection autoscroll, reading position restore, undo/redo, stable folder picker navigation, and save-back hooks for files inside archives.

## Large documents

The bounded Kotlin page engine opens large ordinary files and granted URI
documents without allocating or copying the entire file. It reads 32 KiB
windows, preserves UTF-8 and UTF-16 character boundaries, and keeps only four
windows in memory. Seekable whole-file descriptors support start, end and
64-bit byte-offset jumps; pipes and provider slices use sequential reads.
Malformed encoding is labeled, not silently written back.

Large or layout-heavy documents open in the same unified editor interface
(read-only, with line numbers, wrapping, font settings, search bar and tools
sheet) backed by a bounded 4-window streaming viewer with selection and
current-window find. Scrolling automatically loads adjacent windows and keeps
at most 128 KiB decoded in memory. No partial document enters the editable
session or save path. Small files retain the normal editor. The initial
editable-byte probe is capped at 128 KiB plus one byte, and dense lines, huge
pastes and oversized paragraph layouts are guarded independently. Archive
entry decompression still obeys the host's existing 2 MiB safety limit;
no archive is extracted or rewritten just to view its contents.

## Saving and editing

- **Save** and **Save as…** write the snapshot captured when the operation starts. Edits made during the write remain in the editor as a newer draft.
- **Save & close** closes only when that snapshot still matches the editable contents. Moving the cursor alone does not count as an edit.
- If another window has saved or reloaded the document, the older window cannot overwrite it. Use **Save as…** to keep your draft before reloading.
- **Save as…** refuses to replace the archive containing the open member, including through a path alias. Choose a separate destination for the exported file.
- Android grants access to external documents. If a provider allows reading but not writing, use **Save as…** to create a copy. Saving back into an archive also depends on the host KArchiver app and the archive format.
- The editor follows the caret when the viewport shrinks and scrolls while selection handles move. Holding a handle still at an edge does not continuously scroll.

The optional [Android UI regression suite](tests/ui/README.md) uses synthetic local documents and a simulated keyboard resize. It does not replace testing a real keyboard, storage provider, or archive.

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

## License

The original karchiver-tools source code is licensed under the
[GNU General Public License, version 3 only](LICENSE) (GPL-3.0-only).
Copyright (C) 2026 kerneldroid / sysrv64 contributors.

The debug and release AARs include the license in
`assets/licenses/karchiver-tools-GPL-3.0-only.txt`.

Third-party dependencies and generated Gradle wrapper files retain their
respective licenses and notices.
