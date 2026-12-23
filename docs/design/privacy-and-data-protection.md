# Privacy, Retention & Data-Protection Model (v2.0 Cloud Features)

Defines what Tempo's 2.0 cloud features store, where they store it, how it is protected, how long
it lives, what the service deliberately refuses to collect, and every privacy/compliance artefact
that must ship before any cloud-enabled build reaches users. Decided in #279; pairs with
[`sync-boundary.md`](sync-boundary.md) (#278) and shapes account deletion (#293) and backend
hosting (#280).

**Foundational rule:** Tempo stays **local-first and local-only by default**. A user who never
enables Google Drive backup and never shares/joins a shared list creates no cloud account and sends
zero network traffic.

---

## 1. Encryption Posture

| Surface | Protection | Who can read plaintext |
|:---|:---|:---|
| **Local database (`TempoDatabase`)** | SQLCipher AES-256 at rest; key hardware-bound in Android Keystore ([`DB_ENCRYPTION.md`](../DB_ENCRYPTION.md)) | Only this device |
| **Manual `.tempo` export & Google Drive backup** | Client-side AES-256-GCM before upload, keyed from user passphrase ([`BACKUP_FORMAT.md`](../BACKUP_FORMAT.md), [`drive-backup-key-model.md`](drive-backup-key-model.md)) | Only someone with the backup passphrase (not Google, not Tempo) |
| **Shared-list sync backend (2.0)** | **TLS 1.3 in transit + provider-managed encryption at rest** (PostgreSQL encrypted volumes & encrypted backups). **Explicitly NOT end-to-end encrypted (E2EE) in 2.0.** | Shared-list members and the Tempo backend service |

### Why shared lists are NOT E2EE in 2.0 (conscious, revisitable decision)

True E2EE for collaborative shared lists conflicts directly with 2.0's architecture and solo-
maintainer risk budget:

1. **Server-side 3-way merge (#29):** Our conflict-resolution model relies on the server inspecting
   sparse field patches, enforcing atomic field groups, handling dangling section deletes, and
   rejecting the seeded Inbox `uid`. With opaque E2EE ciphertext blobs, all merge logic would have
   to move to client-side CRDTs or encrypted op-logs.
2. **Group key distribution & revocation:** Inviting new members and revoking removed members with
   forward secrecy requires per-list symmetric keys, per-user asymmetric keypairs, authenticated
   key exchange, and client-driven key rotation on every membership removal (including concurrent
   offline rotations).
3. **Account recovery (#292):** Linking a Google/Apple identity would not recover E2EE keys on a
   wiped phone or future cross-platform client without a second user-managed recovery secret.

**Honesty requirement:** Because Tempo positions itself as privacy-first and local-first, this
distinction must be stated plainly — never implied away — in the Privacy Policy and in the
first-time opt-in screen before a user shares or joins a list: *unshared data never leaves your
device; shared lists are encrypted in transit and at rest on Tempo's EU servers so collaborators
can sync and merge changes, and are not end-to-end encrypted.*

---

## 2. Data Residency Constraint (Input to #280)

**Hard constraint for #280:** Primary backend compute, primary PostgreSQL database, and automated
database backups/snapshots **must reside exclusively within EU/EEA regions** (for example,
Belgium `europe-west1`, Frankfurt `europe-west3` / `eu-central-1`, or Netherlands `europe-west4`).

- Aligns natively with GDPR and avoids EU→US international transfer mechanisms for primary storage.
- Applies to the Tempo sync backend; Google Drive backups live in the user's own Google Drive
  under Google's Privacy Policy and account region.

---

## 3. Data Inventory, Retention & Deletion Rules

Only data permitted by [`sync-boundary.md`](sync-boundary.md) may be stored by the backend.

| Data category | Stored where | Retention period | Deletion trigger & behaviour |
|:---|:---|:---|:---|
| **Shared categories, sections, tasks** (live rows) | Tempo PostgreSQL (EU) | While the shared list has ≥ 1 active member | Hard-deleted when the last member leaves or deletes the list, or when a sole-member owner deletes their account. Individual deleted rows become tombstones. |
| **Sync tombstones** (`uid`, `entityType`, `deletedAt`) | Tempo PostgreSQL (EU) | **180 days** (matches `#281` and `sync-boundary.md`) | Automatically purged by scheduled cleanup after 180 days. Cursors older than 180 days require full resync. |
| **Anonymous account record** (`accountId`, `createdAt`) | Tempo PostgreSQL (EU) | While active | Hard-deleted immediately on account deletion. Orphan unlinked anonymous accounts with **zero** shared lists and **no sync activity for 12 months** are automatically purged. |
| **Linked identity** (optional Google/Apple opaque `(provider, provider_subject)` — **zero email or PII**, #292) | Tempo PostgreSQL (EU) | While linked to an active account | Hard-deleted immediately when unlinked or on account deletion. Optional display label is cached locally on device only and never sent to the server. |
| **Device registry & refresh token hashes** (`deviceId`, opaque token hash, `lastSeenAt`, #290) | Tempo PostgreSQL (EU) | While device is registered | Revoked device row & token hash hard-deleted immediately on device revocation or account deletion. Refresh tokens are stored hashed, never plaintext. |
| **Idempotency keys** (push retry dedup, #294) | Tempo PostgreSQL (EU) | Short rolling window (**7 days**) | Automatically purged after 7 days; stores key + response status/result reference, no raw user payload beyond what is already in live tables. |
| **Operational request logs** (method, route template, status, latency, correlation ID, error code) | Host logging sink (EU) | **7–14 days** rolling retention | Auto-expired by log retention policy. Contains zero user content, tokens, or raw IP addresses. |
| **Service database backups** (PITR / snapshots for disaster recovery) | Postgres provider (EU) | Short rolling window (**7–30 days max**, pinned in #280) | Automatically overwritten/expired on rolling schedule. Defines the outer bound of backup purge after live deletion. |
| **Google Drive backups** (`.tempo` encrypted files) | User's own Google Drive (`appDataFolder`) | 5 newest backups per device; older ones pruned by app | User-controlled via Drive → Settings → Manage apps → Tempo, or revoking Google account access. Tempo servers never touch these files. |

---

## 4. Account Deletion & Data Export Contract (Input to #293)

### Account deletion (`DELETE /v1/account` or equivalent in #293)

- **Local device data is untouched:** Deleting a cloud account removes server state and local cloud
  credentials, returning the app cleanly to local-only mode. The user keeps all their local
  categories and tasks on the device.
- **Immediate live purge:** The account row, linked Google/Apple identity mapping, all device
  registrations, and all refresh token hashes are **hard-deleted synchronously** inside a database
  transaction (not soft-deleted or hidden behind a flag).
- **Backup tail SLA:** Copies that already existed in rolling encrypted database backups age out
  automatically within **≤ 30 days** (or the provider's shorter retention window chosen in #280) and
  are never restored into active service except during disaster recovery.
- **What survives (if anything):** Zero personal identifiers survive. Aggregate, non-identifying
  service metrics (e.g., total request count) carry no account IDs.

### The shared-list problem on account deletion

| Shared-list scenario | Decided behaviour | Shown to user before confirming |
|:---|:---|:---|
| **Owned shared list with other active members** | Ownership transfers automatically to the **earliest-joined active remaining member**. The deleting user's membership row is removed. | *"Shared lists with other members will stay active and ownership will transfer to another member. Delete a list first if you want it removed for everyone."* |
| **Owned shared list with NO other members** | The list and all its server rows (category, sections, tasks, tombstones) are **hard-deleted immediately**. | *"Shared lists only you belong to will be permanently removed from Tempo's servers (your local copy stays on your device)."* |
| **Tasks/sections contributed to lists owned by others** | Items **remain intact** in the shared list so other members do not lose active shared work. Any author attribution (`createdBy`/`updatedBy`/`actorId`) referencing the deleted account is **anonymized / nulled**. | *"Tasks you added to other people's shared lists remain in those lists without your account attached."* |

### Data export (Subject Access / Portability, #293)

- `GET /v1/account/export` (authenticated, rate-limited per account, active caller device verified)
  returns everything the server holds for the calling account as JSON:
  `{ exportVersion, exportedAt, account: { accountId, createdAt, linkedProviders }, devices: [{ id, createdAt, lastSeenAt }], backup: { schemaVersion: 2, appVersion, exportedAt, categories, taskSections, tasks, habits, habitChains, habitChainMembers, settings, focusSessions } }`
  (compatible with [`BACKUP_FORMAT.md`](../BACKUP_FORMAT.md); contains zero token hashes, tokens, or PII).

### Google Play Account Deletion Policy requirement

Because 2.0 allows creating an account inside the app (even an anonymous one, and especially once
Google/Apple linking exists in #292), Google Play requires:
1. An **in-app account deletion path** (`DELETE /v1/account`, exposed at Settings → Cloud account → Delete cloud account), **and**
2. A **public web URL** served at `GET /account/delete` (and `POST /account/delete`) where a user
   who uninstalled the app can delete a Google-linked account directly in the browser after CSRF +
   server-side Google ID token verification. Unlinked anonymous accounts auto-purge after 12 months
   of inactivity (documented directly on `/account/delete`).

Register the deployed public `https://<backend-host>/account/delete` URL in Google Play Console and
`privacy-policy-v2-draft.md` before submitting the first cloud-enabled release.

---

## 5. Data Minimisation — What the Server Deliberately Never Records

The backend must **never** collect, log, or persist:

1. **IP address logs:** Never persist client IP addresses in PostgreSQL or structured log sinks.
   Rate limiting (#290) uses ephemeral in-memory / rolling-window hashed counters that expire within
   minutes and are never written to durable logs.
2. **User content in logs or metrics:** Never log task titles, descriptions, category names,
   section names, attachment names, or full request/response bodies (#287).
3. **Tokens or credentials in logs:** Never log access tokens, refresh tokens, OAuth ID tokens,
   passphrases, or database secrets.
4. **Analytics, telemetry, or crash SDKs:** No third-party analytics, behavioural tracking, or
   advertising SDKs in `:app` or `:backend`.
5. **Device fingerprints or hardware identifiers:** No Android ID, IMEI, advertising ID, MAC address,
   or OS fingerprint. Devices are identified only by a random app-generated UUID minted on
   registration.
6. **Unshared local data or metadata:** The server never receives unshared categories, tasks,
   habits, chains, focus sessions, settings, or even counts of how many local items a user has
   ([`sync-boundary.md`](sync-boundary.md)).
7. **Unnecessary OAuth claims & PII:** On optional Google/Apple account linking (#292), store **only**
   the opaque verified `(provider, provider_subject)` pair in PostgreSQL — **never** store email
   addresses, names, or profile metadata on the backend. An optional display label may be cached
   locally on device only and is never transmitted to the server. Never request contacts, profile
   photos, calendar, or broader Drive scopes (`drive.appdata` only for backup, per
   [`google-drive-backup-scopes.md`](google-drive-backup-scopes.md)).

---

## 6. Play Store Data Safety Declaration Draft (Backend Sync + Google Drive Backup)

Play Console's Data Safety declaration must cover **both** optional Google Drive backup (#306) and
optional Shared Lists sync (2.0) in one consistent submission before the first build with either
feature enabled goes to production.

> **Verify against Google Play's latest Data Safety taxonomy right before submission** (Google
> periodically refines category labels and exemptions).

### High-level questionnaire answers

- **Does your app collect or share any of the required user data types?** → **Yes** (optional
  features; all collection is user-initiated/opt-in).
- **Is all of the user data collected by your app encrypted in transit?** → **Yes** (HTTPS / TLS for
  both Tempo's backend and Google Drive API).
- **Do you provide a way for users to request that their data is deleted?** → **Yes** (in-app
  account deletion + web deletion URL for Tempo backend; user-controlled Drive app-data deletion
  documented in Privacy Policy).
- **Does your app share user data with third parties?** → **No** (no ads, no analytics, no data
  brokers; cloud infrastructure providers act solely as data processors, and Drive backup writes
  directly to the user's own Google Drive).

### Data types collected (all optional / opt-in)

| Play Data Safety category | Data type | Source feature | Collected? | Shared? | Optional? | Purpose |
|:---|:---|:---|:---|:---|:---|:---|
| **Personal info** | **User IDs** (anonymous account ID, device UUID; opaque Google/Apple `(provider, provider_subject)` if linked) | Shared Lists (2.0) | Yes | No | Yes | App functionality, Account management |
| **App info and performance** | **Diagnostics** *(only if operational error codes/correlation IDs are linked to an account; otherwise not linked to user)* | Shared Lists backend | No *(not linked to personal identity; confirm at #289)* | No | — | — |
| **Files and docs** *(or **App activity / Other user-generated content**)* | **User-created tasks, sections, and category names** | Shared Lists (2.0) | Yes | No *(visible only to collaborators the user explicitly invites)* | Yes | App functionality (syncing shared lists) |
| **Files and docs** | **Encrypted `.tempo` backup archive** | Google Drive backup (#306) | *Check Play guidance:* written directly to the user's own Google Drive (`drive.appdata`) with client-side E2EE; Tempo servers never receive it. Disclose transparently in Privacy Policy and include under optional backup if Play review treats direct-to-Drive upload as off-device transfer. | No | Yes | App functionality (backup & restore) |

**Explicitly NOT collected:** Email address (never sent to or stored on Tempo's servers — optional display label stays device-local only), Name, Location, Financial info, Health & fitness, Messages, Photos & videos,
Audio, Contacts, Calendar, Web browsing, Search history, Device or other IDs (Advertising ID),
Crash logs / third-party analytics.

---

## 7. Artefacts & Release Gates Before Cloud Features Ship

Nothing with cloud sharing or Drive backup enabled may ship to Play production until every item
below is complete:

1. **Privacy Policy (`docs/PRIVACY_POLICY.md`):**
   - Installed v1.x builds link directly to `docs/PRIVACY_POLICY.md` on `main` (`PRIVACY_POLICY_URL`
     in `app/build.gradle.kts`), so `docs/PRIVACY_POLICY.md` stays accurate for today's local-only +
     Drive-backup builds until 2.0 cloud sharing is ready to ship.
   - The full, ready-to-publish v2.0 policy text is staged in
     [`privacy-policy-v2-draft.md`](privacy-policy-v2-draft.md). Replace `docs/PRIVACY_POLICY.md`
     with that draft (updating the `Last Updated` date and filling in the final web account-deletion
     URL and EU host region from #280) in the release PR that enables cloud sharing.
2. **Play Store Data Safety declaration:** Submit the updated declaration from Section 6 in Play
   Console covering both Google Drive backup and Shared Lists sync, including the account-deletion
   URL.
3. **In-app privacy & onboarding copy:**
   - **First-time sharing opt-in sheet / screen:** Plainly state that only the shared category (its
     sections and tasks) leaves the device, that it is stored encrypted in transit and at rest on
     Tempo's EU servers (not end-to-end encrypted), that unshared lists remain local-only, and link
     to the Privacy Policy.
   - **Account deletion confirmation dialog (#293):** Explicitly state local data stays untouched,
     sole-member lists are deleted from servers, multi-member owned lists transfer ownership, and
     items in others' lists remain anonymized.
   - **Google Drive backup setup (#306):** Already warns about unrecoverable passphrase and
     Drive-side deletion; verify wording stays aligned with `docs/PRIVACY_POLICY.md`.
   - **About / Privacy settings:** Ensure the Privacy Policy link remains reachable without an
     account.

---

## 8. Forward-Looking Direction (v1.22 Cleanup & 2.1 AI Posture)

Tracked in [`../ROADMAP.md`](../ROADMAP.md); live policy tables above continue to describe the
currently implemented design until the corresponding PRs land:

- **Planned v1.22 storage & backup simplification:** Tempo plans to retire SQLCipher (via a safe
  one-time reverse migration) and scheduled Google Drive Backup (`#565`), relying instead on OS
  File-Based Encryption + E2EE-gated Android Auto Backup (`disableIfNoEncryptionCapabilities="true"`)
  while keeping manual encrypted `.tempo` export/import permanently. Block Store E2EE will carry
  only the optional Tempo cloud account credential.
- **On-device & OS-delegated AI posture (2.1 direction):** AI features are designed to run
  on-device (Gemini Nano via AICore / ML Kit GenAI) or through explicit, user-triggered OS
  delegation (Android `AppFunctions`, `#477`). Tempo operates zero AI servers and does not send user
  data to third-party cloud LLM endpoints in 2.x.

---

## 9. Changing This Document

Any change to encryption posture, data residency, retention windows, account deletion semantics, or
collected data categories updates this document, [`privacy-policy-v2-draft.md`](privacy-policy-v2-draft.md)
(or live [`PRIVACY_POLICY.md`](../PRIVACY_POLICY.md) once 2.0 ships), and the Play Data Safety
draft in the same PR.
