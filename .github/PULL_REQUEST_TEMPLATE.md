## Summary

<!-- Describe what this PR changes in karchiver-tools and link any related issue (Fixes #...). -->

## Affected Module(s)

- [ ] `karchiver-text` (Text Editor / Viewer)
- [ ] New companion tool module
- [ ] Build / Gradle / CI / DevOps
- [ ] Documentation

## Type of Change

Use a conventional PR title prefix (`feat(karchiver-text):`, `fix(karchiver-text):`, `refactor:`, `docs:`, `ci:`) so `pr: *` labels are applied automatically.

- [ ] New feature or module (`pr: feature`)
- [ ] Bug fix (`pr: fix`)
- [ ] Refactor / performance (`pr: refactor`)
- [ ] Documentation (`pr: docs`)
- [ ] CI / tooling (`pr: ci`)
- [ ] Breaking contract change with `KArchiver` (`pr: breaking`)

## Verification

- [ ] `python3 -m unittest discover -s tests -p "test_*.py" -v` passes
- [ ] `./gradlew testDebugUnitTest lintDebug assembleDebug` passes standalone
- [ ] EN / RU / ZH string resources stay in parity (if UI strings changed)
- [ ] Verified compatibility with `sysrv64/KArchiver` host contracts (if public API in `api/` changed)
- [ ] No comments added to Kotlin code and no emojis in code, commits, or UI
