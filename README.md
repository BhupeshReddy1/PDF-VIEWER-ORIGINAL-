# PDF Viewer (Original)

A simple, ad-free, offline PDF viewer for Android. No Google services, no tracking, no internet permission.

## Features
- Shows up in **Open with** and the **Share** menu for PDF files
- Opens **password-protected** PDFs (asks for the password)
- Smooth page scrolling, pinch-to-zoom, +/- zoom buttons, page counter
- **Save a copy** anywhere you like (Downloads, any folder, Google Drive) from the ⋮ menu
- **Share** the open PDF to WhatsApp, Gmail, Drive, Bluetooth, etc.
- Light/dark mode follows your phone
- Temporary copies of opened files are deleted automatically

## Install
1. Go to the **Releases** page of this repo.
2. Download the latest `PdfViewer-vX.Y.Z.apk` on your phone.
3. Open it and allow "install from this source" when Android asks.
4. New versions install over the old one, keeping the app as is.

## Project layout
| Path | What it is |
|---|---|
| `app/src/main/java/app/pdflite/reader/PdfEngine.kt` | All PDF loading/rendering (swap the engine here) |
| `PdfViewModel.kt` | Opening files, password handling |
| `PdfScreens.kt` | The UI (viewer, password dialog) |
| `AndroidManifest.xml` | "Open with" / Share registration |
| `.github/workflows/ci.yml` | Tests + build on every push / PR |
| `.github/workflows/release.yml` | Builds and publishes the APK when you push a tag |

## Settings you may want to change
- **App name** on the home screen: `app/src/main/res/values/strings.xml`
- **Application ID** (internal unique ID, pick once and keep): `applicationId` in `app/build.gradle.kts`, e.g. `io.github.<your-username>.pdfviewer`

## One-time: set up the signing key
Android only installs updates signed with the same key as the installed version, so create one key and keep reusing it.

1. Create the key (needs Java):

       keytool -genkeypair -v -keystore release.jks -alias pdfviewer -keyalg RSA -keysize 4096 -validity 36500

2. Copy it as text (macOS: `base64 -i release.jks | pbcopy`, Linux: `base64 -w0 release.jks`).
3. In GitHub: **Settings -> Secrets and variables -> Actions -> New repository secret**, add:

   | Secret | Value |
   |---|---|
   | `KEYSTORE_BASE64` | the copied text |
   | `KEYSTORE_PASSWORD` | your keystore password |
   | `KEY_ALIAS` | `pdfviewer` |
   | `KEY_PASSWORD` | your key password |

4. **Back up `release.jks`** somewhere safe (password manager / USB). Never commit it. If you lose it, future releases can't update installed copies.

## Publishing a release
    git tag v0.1.0
    git push origin v0.1.0

The **Release** workflow runs tests, builds a signed APK and attaches it (plus a SHA-256 checksum) to a new GitHub Release. Watch it under the **Actions** tab.

## Continuous integration
`ci.yml` runs unit tests, lint and a debug build on every push to `main` and every pull request, and uploads the debug APK as a downloadable artifact.

## Building locally
Open the folder in Android Studio, or install Gradle 8.10+ and run `gradle assembleDebug`. To generate the Gradle wrapper: `gradle wrapper --gradle-version 8.10.2`.

## Ideas for later
Recent files list, remember last page, text search, double-tap zoom, more file types (images, text, EPUB).

## License
Add a license of your choice (e.g. MIT). PDF rendering uses [PdfBox-Android](https://github.com/TomRoush/PdfBox-Android) (Apache 2.0).
