# Changelog

## Unreleased

### Preview, syntax, and rendering performance
- Unify large-file reading with the main editor UI (header, animated search bar, line-number gutter, scrollbar, rounded sheet, tools sheet and jump dialog) backed by a bounded 4-window streaming engine with automatic bidirectional loading, UTF-16 odd-length reverse paging, and exact line-number restoration at start.
- Bound preview and syntax rendering resource usage for large files (`PreviewResourceBoundsTest`).
- Eliminate long-file and IME input lag in the editor and highlighter.
- Replace the persistent JSON banner with palette-harmonized syntax status notifications; auto-hide the Valid JSON banner and restore JSON preview reading position.

### UI polish and navigation
- Stabilize folder list height during navigation in `FolderPickerDialog`.
- Adopt expressive chip shapes, horizontal edge fades, and balanced motion scheme tokens.
- Add edge selection autoscroll, reading position restore, and edit/preview synchronization.

### Distribution
- Include the GPL-3.0-only license in debug and release AARs.

### Saving and document handling
- Separate archive sessions when file or entry names contain the session key delimiter.
- Prevent Save as… from overwriting the source archive with exported text.
- Keep edits made during Save or Save as…, including when navigating away from a new document. Close only when the saved snapshot still matches the editable draft.
- Retain editor selection, destination and confirmation state across Activity recreation. Do not store the password typed in a dialog in saved Android state.
- Reject stale saves, conflicting writes to the same archive in one process, and overwrites that changed after confirmation. Preserve the draft on conflicts.
- Reject lossy encoding conversions. Handle BOM, LF/CRLF and limits in bytes; show a warning when interpreting otherwise unidentified invalid UTF-8 as ISO-8859-1.
- Show ordinary I/O errors for local files and external documents rather than requesting archive passwords. Offer a retry when a destination folder cannot be read.

### Search, navigation, and JSON
- Follow a moving selection and keep the caret visible when the viewport shrinks, without repeatedly restoring the old scroll position on focus.
- Search and replace across the whole document, with a size guard for large replacements. Sample scrollbar markers independently of the result list.
- Preserve number spelling, property order and duplicate keys during JSON formatting. Validate syntax and change only whitespace outside strings.
- Count Unicode code points and keep search controls usable in narrow layouts.

### Verification scope
- Standalone JVM and Python checks cover save lifecycle, codec, JSON, search, viewport, and workspace hygiene. See [the optional Compose/Robolectric suite](tests/ui/README.md) for synthetic editor and Activity tests.
- Activity recreation is not process-death recovery. Filesystems with unreliable modification timestamps and external writers cannot be covered by an in-process guard. Physical keyboards and storage providers need separate testing.
