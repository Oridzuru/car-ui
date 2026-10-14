# Car UI deep review and project organization plan

> Execute inline with the executing-plans workflow. Independent reviewers inspect changes without editing shared files.

**Goal:** Fix verified task/display/input lifecycle defects, create a maintainable patch engineering layout, validate a fresh build, then initialize Git as requested.

**Architecture:** Keep injected Android code, compile-only interfaces and assets in app/. Keep test source in tests/ and dependency-free Python orchestration in scripts/. Generated Android/APK work goes in build/, downloaded dependencies in cache/, raw original APKs in inputs/, and versioned deliverables in outputs/. Preserve the entire previous work tree under archive/work with an ignored compatibility symlink work -> archive/work.

**Tech Stack:** Java8 module, Android35 API compilation/min24/target34 original APK, JDK17, build-tools36.1.0, Apktool3.0.3, RobolectricAndroid10 and native renderer, Python3.

**Spec:** User request in current conversation: deep review/fix this round, create and organize engineering directories, then git init. Vehicle remains offline; no ADB. Retain legacy mode, original vehicle controls, 85/100 map density and latest lyrics.

## Constraints

- Do not commit, stage, push, create remotes or replace the current test signing certificate.
- Preserve original inputs, all historical output APKs/source archives, raw device evidence and all old work files.
- Exclude signing material, APK inputs/outputs, raw device evidence, decompiled code, dependencies and build caches from Git.
- Fullscreen explicit main-display routing must apply to legacy navigation too.
- Reclaim a previously embedded app when opening it externally as music.
- Match the original client asynchronous disconnect ordering without adding ACK waits or blocking the UI.

## Tasks

- [x] Add regressions for legacy navigation main-display options, split-to-music reclamation and asynchronous failed-UP cancellation; reproduce failures; fix and run logic suite.
- [x] Copy sources/assets/tests into canonical directories; archive old work with inventory/hash verification and compatibility symlink.
- [x] Centralize paths/toolchain configuration. Make test production/test classes independent of build classes. Remove tracked hardcoded user paths/signing fallback, keep local ignored signing configuration.
- [x] Implement prepare/build/verify/test/package wrappers using project-relative paths and checked subprocesses. Prepare from pristine original input and include original resources/smali validation baselines automatically.
- [x] Verify exact final APK is re-decoded before auditing; fail closed on missing baselines, stale verification trees or tests/stubs leaking into APK.
- [x] Run tooling tests, logic/native/JVM/smali tests, fresh prepare+signed build+APK/resource checks and source archive verification.
- [x] Write rebuild/setup/review/migration docs and ignore rules. Independent final review.
- [x] Initialize Git in car-ui only after directories/checks are complete, inspect ignored/untracked files and report no commits/remotes.

## Review focus

- Failed terminal touch writes are reported asynchronously; cancellation must survive until reconnect.
- Legacy view intents and music application opens can move existing tasks between displays.
- Newly cloned projects have no generated caches; rebuild must not depend on ignored historical files.
- Verification must never accept an empty baseline or inspect a different APK than the final signed artifact.
- Archive paths must remain readable, and generated/private content must not appear as Git candidates.
