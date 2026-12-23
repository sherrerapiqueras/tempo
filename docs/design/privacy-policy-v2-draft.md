<!--
STAGED DRAFT — DO NOT LINK FROM INSTALLED v1.x BUILDS YET.

Ready-to-publish replacement for `docs/PRIVACY_POLICY.md` when milestone 2.0 enables optional
Shared Lists sync. Before swapping this into `docs/PRIVACY_POLICY.md` in the cloud-sharing release
PR:
1. Update "Last Updated" to the release date.
2. Confirm the exact EU hosting region chosen in #280 and backup retention tail (<= 30 days).
3. Replace `[ACCOUNT_DELETION_URL]` with the deployed public `https://<backend-host>/account/delete` URL (#293).
4. Confirm Section 3 matches the locked #292 decision (opaque `(provider, provider_subject)` only; zero email or PII stored on Tempo's servers).
-->

# Privacy Policy for Tempo

**Last Updated: [RELEASE_DATE]**

This Privacy Policy describes how your personal information is handled in the **Tempo** mobile
application ("the App") and its optional cloud services.

### 1. Local-First by Default

Tempo is designed with a **privacy-first, local-first** approach.

* **No account required:** You can use Tempo's tasks, categories, habits, routines, and focus timer
  completely offline without creating an account or connecting to our servers.
* **Local storage:** By default, all of your data is stored **locally on your device** in an
  encrypted database (SQLCipher). Nothing leaves your device unless **you** explicitly turn on one
  of the optional cloud features described below:
  * [Google Drive backup (optional)](#2-google-drive-backup-optional)
  * [Shared Lists (optional)](#3-shared-lists-optional)
* **OS backups:** Android may include portions of the App's data in a system backup when device
  backups are enabled; those backups are governed by your operating system and backup-provider
  settings. Local database keys and backup passphrases are excluded from Android system backups.
* **No analytics, ads, or tracking:** The App does not use third-party analytics, advertising,
  profiling, or tracking SDKs.

### 2. Google Drive Backup (Optional)

The App can back up your data to your own Google Drive. It is **off by default**, and nothing is
sent to Google unless you turn it on in Settings → Backup & Restore → Google Drive backup, or choose
to restore from Google Drive during setup.

* **What the App can access:** only the `drive.appdata` permission, which gives the App a private,
  hidden folder in your Google Drive. The App **cannot see, open, or change any of your other Drive
  files**, and the folder does not appear in the Drive interface. Google shows you this permission
  and asks for your consent before anything is sent. Drive backup does not request your name, email
  address, or profile, and does not read them.
* **What is stored there:** encrypted backup files of your tasks, habits, categories, routines, and
  settings. Each file is encrypted **on your device, before upload**, with AES-256-GCM using a key
  derived from a backup passphrase that you choose. File names contain a random identifier for your
  installation and the time of the backup; they contain no personal information. The App keeps the
  five most recent backups for each device and deletes older ones.
* **Who can read it:** only someone who knows your backup passphrase. Google stores the files but
  cannot decrypt them, and we never receive them: the data goes directly from your device to your
  Google Drive. Google's handling of the stored files is covered by
  [Google's Privacy Policy](https://policies.google.com/privacy).
* **Your passphrase:** stored only on your device, encrypted with a key held by the Android
  Keystore (and optionally synced via encrypted Android Block Store when enabled for device
  transfers), so scheduled backups can run without asking you. We never receive it and cannot
  recover it: if you lose it, your Drive backups cannot be restored.
* **Turning it off and deleting backups:** turning Google Drive backup off in the App stops new
  backups and erases the passphrase from your device; backups already in Drive stay there until you
  delete them. To delete them, open Google Drive → Settings → Manage apps → Tempo → Delete hidden
  app data. Removing Tempo's access to your Google Account
  ([myaccount.google.com/connections](https://myaccount.google.com/connections)) also deletes the
  folder.

Tempo's use and transfer of information received from Google APIs adheres to the
[Google API Services User Data Policy](https://developers.google.com/terms/api-services-user-data-policy),
including the Limited Use requirements.

### 3. Shared Lists (Optional)

Tempo lets you optionally share a category (a list) with other people. Shared Lists are **off by
default**. If you never share a list or join someone else's shared list, the App never creates a
cloud account and never contacts Tempo's servers.

* **What leaves your device:** **only** the categories you explicitly share (or join), along with
  the sections and tasks inside those shared categories (including their subtasks and completed
  history) and deletion records (tombstones) for items deleted from those shared lists. Unshared
  categories, unshared tasks, task attachments, habits, habit chains, focus sessions, and device
  settings **never** leave your device.
* **Account identity:** When you first share or join a list, Tempo creates an **anonymous cloud
  account** (a random account ID and device ID) with no email or sign-up form required. You may
  optionally link a Google or Apple account later so you can recover your shared lists on a new
  device; if you do, Tempo's servers store **only** the opaque verified provider account identifier
  (`provider` and `provider_subject`) — **never** your email address, name, or profile photo. An
  optional display label may be cached locally on your device only and is never sent to our servers.
* **Encryption and visibility:** Data sent to Tempo's Shared Lists servers is protected with
  **TLS encryption in transit** and **encryption at rest** on our servers. Shared Lists are **not
  end-to-end encrypted**: our servers process list changes so collaborators can merge concurrent
  edits reliably and invite new members. Anyone you invite to a shared list can read and edit the
  tasks in that list.
* **Where your data is stored:** Tempo's Shared Lists servers, PostgreSQL database, and automated
  database backups are hosted exclusively within the **European Union / EEA**.
* **What we never collect:** We do not log your IP address to persistent storage, do not log task
  titles or descriptions, do not collect device fingerprints or advertising IDs, and do not sell or
  share your data with third parties for advertising or analytics.
* **Retention:**
  * Shared list contents are kept while the list has at least one active member.
  * Deletion records (tombstones) for items deleted from shared lists are retained for **180 days**
    so offline devices stay in sync, then permanently purged.
  * Operational server logs (containing only route templates, status codes, timings, and
    correlation IDs — never user content or tokens) are retained for up to **14 days**.
  * Inactive anonymous accounts that have not been linked to Google/Apple, belong to no shared
    lists, and have had no sync activity for **12 months** are automatically purged.
  * Rolling encrypted server database backups are retained for up to **30 days** for disaster
    recovery.
* **Exporting your data:** You can export everything Tempo's servers store for your account at any
  time from Settings → Cloud account → Export cloud data (`GET /v1/account/export`). The JSON export
  contains your account metadata, registered device timestamps (never tokens or hashes), and any
  shared-list data in a `BACKUP_FORMAT.md`-compatible envelope.
* **Deleting your account:** You can delete your cloud account at any time in the App (Settings →
  Cloud account → Delete cloud account) or online at `[ACCOUNT_DELETION_URL]` (`/account/delete`).
  Unlinked anonymous accounts with zero shared lists and no sync activity for 12 months are
  automatically purged. When you delete your account:
  * Your local data on your device is **untouched**, and the App returns to local-only mode.
  * Your cloud account, linked Google/Apple identity, device registrations, and authentication
    tokens are **permanently deleted immediately** from live systems.
  * Shared lists that only you belong to are permanently deleted from our servers immediately.
  * Shared lists you own that other members still use have ownership transferred to the
    earliest-joined remaining member so their lists are not destroyed (delete a list first if you
    want it removed for everyone).
  * Tasks you added to shared lists owned by others remain in those lists with your account
    attribution removed/anonymized.
  * Residual copies in rolling encrypted server database backups age out automatically within **30
    days**.

### 4. Fonts

The App includes Google Sans Flex font files within the application package. It does not connect to
Google's servers to download fonts at runtime.

### 5. Permissions

The App requests the following permissions to function correctly:

* **`android.permission.INTERNET`:** Used only for the optional Google Drive backup/restore and
  optional Shared Lists sync. The App makes no network connections if you do not enable those
  features.
* **`android.permission.POST_NOTIFICATIONS`:** Allows the App to display task and habit reminders
  on Android 13 and above.
* **`android.permission.SCHEDULE_EXACT_ALARM`:** Allows the App to deliver reminders at the times
  you schedule.
* **`android.permission.POST_PROMOTED_NOTIFICATIONS`:** Allows supported Android versions to present
  eligible reminder notifications more prominently.
* **`android.permission.RECEIVE_BOOT_COMPLETED`:** Allows the App to restore scheduled reminders
  after your device restarts.

### 6. Data Security

* **Local database:** Your tasks, habits, and routines are stored in an encrypted local database
  (SQLCipher). The encryption key is generated on your device and protected by the Android
  Keystore; it never leaves your device.
* **Backup exports:** Exported `.tempo` files and Google Drive backups are encrypted on your device
  with a passphrase you choose. We never see or store your passphrase and cannot recover it.
* **Shared Lists servers:** Protected with TLS in transit, encrypted storage at rest, hashed
  refresh tokens, strict EU data residency, and zero user content in operational logs.
* Because local data lives on your device, its overall security also depends on your device's own
  security (PIN, password, or biometric lock).

### 7. Your Rights (GDPR and Applicable Laws)

If you use Tempo's optional Shared Lists cloud service, you have the right to access, export,
correct, or delete the data we hold about you, and to withdraw consent by leaving shared lists or
deleting your cloud account at any time. You also have the right to lodge a complaint with your
local data-protection supervisory authority. To exercise any right or ask a question, contact us at
the address below.

### 8. Changes to This Privacy Policy

We may update this Privacy Policy from time to time. We will notify you of material changes by
posting the updated Privacy Policy within the App or on our store listing.

### 9. Contact Us

If you have any questions, requests, or suggestions about this Privacy Policy, contact us at:
mandrecode@gmail.com
