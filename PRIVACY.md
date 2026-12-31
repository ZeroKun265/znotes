# ZNotes Privacy Policy

**Last updated:** December 31, 2026

**ZNotes** (`com.zerokun265.znotes`) is a 100% free and open-source (GPL v3), offline-first handwriting, whiteboard, and PDF annotation app for Android.

Your privacy is fundamental to ZNotes: **we do not collect, store, sell, or share any personal data, telemetry, analytics, crash reports, or advertising identifiers.** There are no ZNotes developer servers.

---

## 1. Local Storage & Offline-First Operation

All notebooks (`.onote`), library metadata, custom templates, covers, stickers, settings, and optional audio recordings are stored locally on your device. ZNotes works 100% offline without any account.

- **Microphone (`RECORD_AUDIO`):** Used only when you explicitly start a voice recording inside a note. Recordings are saved strictly locally inside your `.onote` file and never uploaded unless you enable sync to your own storage provider.
- **Offline OCR & Math Recognition:** Optional ONNX models are downloaded only when you choose to install them and run entirely on-device.

---

## 2. Optional Cloud & Folder Synchronization

Sync is completely optional and disabled by default. If you choose to enable synchronization, your device communicates **directly** with the storage target you configure—never through any ZNotes developer server:

- **Local Sync Folder (SAF / Syncthing):** Reads and writes only inside the device folder you explicitly grant via Android's Storage Access Framework.
- **Nextcloud / WebDAV:** Connects directly to the server you specify using your credentials or a Nextcloud Login Flow v2 App Password. Credentials are encrypted on-device with Android Keystore (`AES/GCM/NoPadding`) and revoked on disconnect when created via Login Flow v2.
- **Google Drive:** Connects directly from your device to Google Drive via OAuth 2.0 (PKCE).

---

## 3. Google Drive API Data Usage & Limited Use Disclosure

If you choose to connect **Google Drive** in ZNotes:

- **Data Accessed:**
  - `https://www.googleapis.com/auth/drive.file` — grants ZNotes access **only** to the dedicated sync folder (e.g. `ZNotes`) and files that ZNotes itself creates. ZNotes **cannot** view, list, read, modify, or delete any other files in your Google Drive.
  - `https://www.googleapis.com/auth/userinfo.email` — used solely to display which Google account is currently connected in ZNotes Settings.
- **How Data Is Used:** Accessed Drive files are used exclusively to perform user-initiated or user-enabled two-way synchronization of your ZNotes notebooks, library metadata, custom templates/covers/stickers, and optional portable settings between your own devices.
- **Storage, Sharing & Deletion:**
  - Your Google OAuth access and refresh tokens are stored **only on your device**, encrypted at rest with Android Keystore (`AES/GCM/NoPadding`).
  - No Google user data is ever sent to, stored by, or shared with the developer or any third party, nor used for advertising, profiling, or AI/ML model training.
  - Tapping **Disconnect** in ZNotes Settings revokes the OAuth token with Google and deletes all stored local sync credentials. You can also revoke access anytime from your [Google Account Permissions](https://myaccount.google.com/permissions) page, and delete the `ZNotes` folder directly in Google Drive.
- **Limited Use Compliance:** ZNotes' use and transfer to any other app of information received from Google APIs adheres to the [Google API Services User Data Policy](https://developers.google.com/terms/api-services-user-data-policy), including the Limited Use requirements.

---

## 4. Open Source & Transparency

ZNotes is fully open source under the GNU General Public License v3. You can audit the entire source code at:
https://github.com/ZeroKun265/znotes

## 5. Contact

If you have questions about this privacy policy, please contact:
**davidegiambirtone265@gmail.com**
