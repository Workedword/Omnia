# Building an update, not a rebuild

This project is big enough that a from-scratch build costs about half an hour and roughly 6 GB,
while an incremental build of the same change costs two to four minutes at 4 GB. The difference is
not the machine, it is the build directory. This note is how we keep it warm.

## The rule

**One worktree per branch. Never switch branches inside a worktree, and never delete
`app/build/generated` or `app/build/kspCaches` unless a build is broken beyond recovery.**

Both rules exist because switching branches invalidates the generated KSP/Hilt state, which turns
the next build into a cold one. That is the only case that needs 6 GB.

## Normal update

```powershell
.\scripts\build-update.ps1
```

That does an incremental single-ABI build, copies the artifact to `dist/` with a versioned name and
writes `dist/SHA256SUMS.txt`. Expect two to four minutes when the tree is warm.

With a version bump so the television's updater sees it as new:

```powershell
.\scripts\build-update.ps1 -BuildNumber 1 -VersionName 0.4.1
```

`-BuildNumber` maps to the fork's own `livetvBuildNumber` (versionCode = 1081 * 100 + n).

## When a cold build is unavoidable

```powershell
.\scripts\build-update.ps1 -Cold -BuildNumber 1 -VersionName 0.4.1
```

`-Cold` passes a 6144m heap for that one build. It is the only case that needs it, it still takes
about 30 minutes, and it must not become the habit: the point of the process is to never need it.

## Verification the script does not do for you

The script builds and copies. It does not prove the artifact is right. Before handing an APK over,
check the things that have actually broken before:

- `aapt2 dump badging`: package is `io.github.workedword.omnia.looktest`, `application-label` is
  `Omnia` on every locale entry, `native-code` is `armeabi-v7a` only.
- `apksigner verify`: exit 0, signer is the local Android Debug certificate.
- The file's mtime is after the last source commit. A hash that predates the commit is a stale file,
  which has already been reported once as a new build.
- Only one `.apk` in `dist/` besides clearly labelled `STALE-` and `SUPERSEDED-` artifacts.

## Installing over the current build

The package is `io.github.workedword.omnia.looktest`, signed with the local debug key, so a new build
installs over the previous one without uninstalling. If the signer ever differs the install fails
with `INSTALL_FAILED_UPDATE_INCOMPATIBLE`, which means the key changed, not the APK.

The television is 32-bit (`armeabi-v7a`, Android 8.0). An arm64 build is rejected with
`INSTALL_FAILED_NO_MATCHING_ABIS`.
