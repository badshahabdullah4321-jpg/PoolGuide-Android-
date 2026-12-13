# PoolAimGuide

A visual-only Android aim-guide overlay for landscape 8 Ball Pool gameplay. The overlay does not tap, shoot, or control the game.

## App configuration

- Application ID: `com.poolguide.app`
- Minimum SDK: 24
- Target / compile SDK: 35
- Java: 17
- Android Gradle Plugin: 8.7.3
- Kotlin: 2.0.21
- Release version: `1.0.0-rc1` (versionCode `2`)

## Debug APK

GitHub Actions workflow **PoolAimGuide debug APK** runs on pushes to `main` and manual dispatch. It generates a Gradle 8.9 wrapper in CI, runs `./gradlew assembleDebug --stacktrace`, and uploads the `PoolAimGuide-debug-apk` artifact.

Open the repository's **Actions** tab, select **PoolAimGuide debug APK**, open a successful run, and download the artifact from **Artifacts**.

## Private release keystore generation

Create the keystore on a trusted local computer. Do not upload the keystore file to this repository, commit it, or send it in chat. Keep a separate encrypted backup because losing it prevents updates signed with the same application identity.

Generate a JKS keystore and key (the command prompts for passwords and certificate details):

```bash
keytool -genkeypair -v -storetype JKS \
  -keystore release-keystore.jks \
  -alias poolaimguide \
  -keyalg RSA -keysize 4096 -validity 10000
```

Encode it as one uninterrupted Base64 string.

**Linux:**
```bash
base64 -w 0 release-keystore.jks > release-keystore.base64
```

**macOS:**
```bash
base64 < release-keystore.jks | tr -d '\n' > release-keystore.base64
```

**Windows PowerShell:**
```powershell
[Convert]::ToBase64String([IO.File]::ReadAllBytes("release-keystore.jks")) |
  Set-Content -NoNewline release-keystore.base64
```

Open `release-keystore.base64` locally and copy its entire contents. The Base64 text is private signing material too; do not commit it or post it publicly.

## GitHub Actions repository secrets

In GitHub, open **Settings → Secrets and variables → Actions → New repository secret** and add these exact names:

| Secret name | Value |
|---|---|
| `RELEASE_KEYSTORE_BASE64` | Entire one-line Base64 content of `release-keystore.base64` |
| `RELEASE_STORE_PASSWORD` | Keystore password chosen during key generation |
| `RELEASE_KEY_ALIAS` | `poolaimguide` (or the exact alias you created) |
| `RELEASE_KEY_PASSWORD` | Password for the key alias |

Never put these values in source files, workflow YAML, committed `gradle.properties`, issue comments, or chat messages. The release workflow decodes the keystore only into the GitHub runner's temporary directory, uses it for signing, and removes that file in an always-run cleanup step.

## Local release signing (optional)

For a local release build, put these properties in your user-level Gradle properties file (not the repository):
- Linux/macOS: `~/.gradle/gradle.properties`
- Windows: `%USERPROFILE%\.gradle\gradle.properties`

```properties
RELEASE_STORE_FILE=/absolute/path/to/release-keystore.jks
RELEASE_STORE_PASSWORD=your-keystore-password
RELEASE_KEY_ALIAS=poolaimguide
RELEASE_KEY_PASSWORD=your-key-password
```

Alternatively, provide the same four names as environment variables. Then run:

```bash
./gradlew assembleRelease --stacktrace
```

The Gradle release signing configuration reads Gradle properties first and environment variables second. Do not put real passwords in a repository-level file.

## Signed release APK

After all four GitHub Actions secrets are configured:
1. Open **Actions → PoolAimGuide signed release APK → Run workflow**.
2. Select the `main` branch and start the workflow.
3. On success, download `PoolAimGuide-release-apk` from the run's **Artifacts** section.

Pushing a version tag matching `v*` (for example `v1.0.0-rc1`) also triggers the release workflow. CI runs `assembleRelease`, verifies the APK using both `apksigner` and `jarsigner`, and uploads the signed APK as an artifact.

## Overlay permissions and operation

The app requests **Display over other apps** first, then Android MediaProjection screen-capture consent. The overlay is transparent, non-touchable and non-focusable. Stop it from the app's **Stop overlay** button or Android's active-app controls.

## Detection and trajectory notes

The detector samples frame pixels, groups connected ball-like regions, rejects elongated components, estimates cue/solid/striped appearance, and smooths nearby detections across frames. The table corners are estimated from felt-color extrema and stabilized over four frames. The trajectory engine computes normalized rectangular-rail reflections and projects them through the table quadrilateral.

These are computer-vision heuristics, not a trained 8 Ball Pool recognizer or a physics-certified solver. Perspective corner estimation, ball classification, cue collision response, and pocket predictions still require real-device gameplay validation before relying on them. The app does not automate gameplay input.
