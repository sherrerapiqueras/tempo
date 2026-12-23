# Privacy Policy for Tempo

**Last Updated: December 23, 2026**

This Privacy Policy describes how your personal information is handled in the **Tempo** mobile
application ("the App").

### 1. Data Collection and Usage

The App is designed with a "privacy-first" and "local-first" approach.

* **Personal Data:** We do not collect, store, or transmit any personal data (such as your name,
  email address, or phone number) to our servers or any third parties.
* **User Content:** All tasks, habits, categories, and routines you create are stored **locally on
  your device** using a Room database. The App does not transmit this data to us by default.
  Android may include the App's data in a system backup when backups are enabled on your device;
  those backups are governed by your operating system and backup-provider settings.
* **Analytics and Tracking:** The App does not use any third-party analytics, tracking, or
  advertising SDKs.

### 2. Optional Cloud Features

Scheduled Google Drive backup has been retired. Users who want an explicit backup file can use
manual `.json` export and import in Settings → Accounts & sync (legacy encrypted `.tempo` files
remain readable on import).

Optional cloud account and sync features are disabled by default in production releases and, when
enabled, only run after you explicitly opt in. See
[`docs/design/privacy-and-data-protection.md`](design/privacy-and-data-protection.md) and
[`docs/design/privacy-policy-v2-draft.md`](design/privacy-policy-v2-draft.md) for the staged
policy covering those optional features.

### 3. Fonts

The App includes Google Sans Flex font files within the application package. It does not connect to
Google's servers to download fonts at runtime.

### 4. Permissions

The App requests the following permissions to function correctly:

* **`android.permission.INTERNET`:** Reserved for optional Tempo Cloud accounts and sync features
  when enabled and opted in. The App makes no network connections if you do not opt in.
* **`android.permission.POST_NOTIFICATIONS`:** Allows the App to display task and habit reminders
  on Android 13 and above.
* **`android.permission.SCHEDULE_EXACT_ALARM`:** Allows the App to deliver reminders at the times
  you schedule.
* **`android.permission.POST_PROMOTED_NOTIFICATIONS`:** Allows supported Android versions to present
  eligible reminder notifications more prominently.
* **`android.permission.RECEIVE_BOOT_COMPLETED`:** Allows the App to restore scheduled reminders
  after your device restarts.

### 5. Data Security

* **Local database & OS backups:** Your tasks, habits, and routines are stored locally in a
  standard SQLite database protected at rest by Android File-Based Encryption (FBE). On Android 12
  (API 31) and newer, Tempo allows Android Auto Backup and device-to-device transfer **only** when
  end-to-end encryption is available (`disableIfNoEncryptionCapabilities="true"`, requiring a device
  screen lock). On Android 7–11 (API 24–30), the database and attachments stay excluded from
  Android Auto Backup.
* **Backup exports:** When you export a backup (Settings → Accounts & sync → Export data), Tempo
  writes a plain `.json` file to the location you choose in the system file picker. Because the
  file is not passphrase-encrypted, treat exported files according to your own storage security
  preferences. Legacy encrypted `.tempo` backups remain readable on import using their original
  passphrase.
* Because your data is stored locally on your device, its overall security also depends on the
  security of your device itself. We recommend using device-level security features such as
  PINs, passwords, or biometric authentication to protect your information.

### 6. Changes to This Privacy Policy

We may update our Privacy Policy from time to time. We will notify you of any changes by posting the
new Privacy Policy within the App or on our official website/listing.

### 7. Contact Us

If you have any questions or suggestions about our Privacy Policy, do not hesitate to contact us at:
mandrecode@gmail.com
