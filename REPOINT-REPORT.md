# Nuvio One -> Omnia backend repoint

## Result

Build succeeded after applying the coordinator's single-ABI standard:

```
.\gradlew.bat ":app:assembleFullDebug" "-Pandroid.injected.build.abi=armeabi-v7a" "-Dorg.gradle.jvmargs=-Xmx3584m -XX:MaxMetaspaceSize=768m" --no-daemon
BUILD SUCCESSFUL in 3m 51s
```

Target artifact (the ABI-injected task writes here, not to outputs/apk):

- Path: `C:\Users\rajm7\AppData\Local\Temp\opencode\omnia-nuvio-looktest-20261204\app\build\intermediates\apk\full\debug\app-full-armeabi-v7a-debug.apk`
- Bytes: 140,183,671
- SHA-256: `A782BBD8DB7637C8FDE005FE4C67B1F76CA468BFDF0492684B488A5C432CBE1A`
- Signature: verified by apksigner; signer `CN=Nuvio Live TV fork` (repo's committed `keystore/livetv-fork.jks`, CI alias/password)

`aapt2 dump badging`:

```
package: name='io.github.workedword.omnia.looktest' versionCode='108100' versionName='0.4.0'
application-label:'Omnia'
native-code: 'armeabi-v7a'
```

The stale APKs still present in `app/build/outputs/apk/full/debug/` are leftovers from the failed multi-ABI packaging attempt; they are not the verified final artifact.

## Repoint evidence

Generated `BuildConfig.java` (full/debug):

```
APPLICATION_ID = "io.github.workedword.omnia.looktest"
VERSION_NAME = "0.4.0"
SUPABASE_URL = "https://omnia.161.97.128.244.sslip.io"
SUPABASE_ANON_KEY = "eyJhbGci...<redacted>"
AVATAR_PUBLIC_BASE_URL = "https://omnia.161.97.128.244.sslip.io/storage/v1/object/public/avatars"
TV_LOGIN_WEB_BASE_URL = ""
DEVICE_LOGIN_WEB_BASE_URL = ""
```

The compiled APK's classes*.dex were decompressed and scanned: the host `omnia.161.97.128.244.sslip.io` and the key prefix `eyJhbGci` are present; the literals `https://nuvio.tv/tv-login` and `https://nuvio.tv/link` are absent.

Key is supplied only through gitignored `local.properties` (169 chars, prefix `eyJhbGci`); it was not added to a tracked file, commit, or this report.

## Sign-in judgement

The UI does not hide the device-code path based on the URL values. All auth entry points
(`MainActivity` first-launch, `NuvioNavHost` Account/AuthSignIn/AuthQrSignIn) render
`AuthQrSignInScreen`, which chooses the form from
`AccountViewModel.usesEmailPasswordLogin`. For the bundled official server that was
`isCustom && emailPasswordAuth`; `ServerConfigurationStore.officialConfiguration()` hardcoded
`emailPasswordAuth = false, tvLogin = true`, so the QR/device-code view was the only path and
blanking the URLs alone would not have changed that.

Minimal source change required:

1. `app/src/main/java/com/nuvio/tv/data/local/ServerConfigurationStore.kt`
   - official capabilities: `emailPasswordAuth = true`, `tvLogin = false` (plus a 2-line comment).
2. `app/src/main/java/com/nuvio/tv/ui/screens/account/AccountViewModel.kt`
   - `usesEmailPasswordLogin` now reads `serverConfiguration.capabilities.emailPasswordAuth`
     instead of requiring `isCustom`, so the bundled config can select the email form.

UI now offers only Supabase email + password sign-in. It calls
`AuthManager.signInWithEmail`, which POSTs to
`${BuildConfig.SUPABASE_URL}/auth/v1/token?grant_type=password` with the publishable key as
`apikey`; both now point at Omnia's backend. The device-code/QR path is not offered
(`useQrLogin = false`), and no Nuvio login portal was invented. The email form is sign-in only:
there is no in-app sign-up control, so existing Omnia accounts are the supported case.

## Other build notes

Earlier attempts failed for environment reasons, then the conventional all-ABI packaging:

1. `ERROR: JAVA_HOME is not set and no 'java' command could be found in your PATH.`
2. `> A problem occurred starting process 'command 'go''` (used local Go 1.27.3 via `NUVIO_GO`)
3. `> Keystore file '...\nuviotv.jks' not found for signing config 'release'.` (used the repo's committed fork keystore via env vars)
4. `> A failure occurred while executing com.android.build.gradle.tasks.PackageAndroidArtifact$IncrementalSplitterRunnable`
   during the five-ABI packaging run. It had already written arm64-v8a and armeabi-v7a APKs;
   the single-ABI build then succeeded cleanly in 3m51s.

No package, version, branding, or unrelated Kotlin was changed. Local build files
`local.properties` and `local.dev.properties` are gitignored and hold the endpoint/key and the
empty login URLs (`local.dev.properties` is needed because the debug build type reads the two
login URLs from dev properties, not local.properties).
