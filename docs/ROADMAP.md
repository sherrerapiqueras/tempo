# Tempo Product & Architecture Roadmap

Strategic direction for Tempo's differentiation, encryption/continuity model, AI posture, and
release sequence. Decided on 2026-12-23 to eliminate overlapping encryption/backup layers and keep
solo-maintainer scope sustainable without compromising Tempo's privacy-first, local-first identity.

---

## 1. Product Positioning & Differentiation

**Craft + pragmatic privacy** — a cohesive, thoughtfully designed app combining tasks, habits,
habit chains, a focus timer, and Spaces:

- **Local-first with zero sign-up wall:** Works immediately offline. No account required to plan
  your day, build routines, or run focus sessions.
- **Transparent, optional cloud:** Cloud sync and sharing are opt-in and clearly explained — never
  implied to be end-to-end encrypted when server-side merging requires plaintext access.
- **Pragmatic multiplatform path:** Android-first today, designed around a language-neutral OpenAPI
  contract so iOS and Web can follow cleanly in 3.0 without turning Tempo into a heavy SaaS or
  VC-style AI wrapper.
- **Useful, quiet AI:** Practical helpers that run on-device or through the OS assistant rather than
  mandatory cloud chatbots or subscription-gated AI inference.

---

## 2. Data, Encryption & Continuity Model

To eliminate overlapping key-management stacks (SQLCipher + Keystore DB key + manual `.tempo`
export + Google Drive E2EE backup + Tempo Cloud + Block Store), Tempo is consolidating onto **two
clean storage layers plus one portable export format**:

| Layer | Mechanism | Who can read plaintext | Purpose |
|:---|:---|:---|:---|
| **1. Personal / local data** *(planned v1.22 cleanup)* | OS File-Based Encryption (Android FBE / iOS Data Protection) + **OS-managed E2EE backup** (Android Auto Backup with `disableIfNoEncryptionCapabilities="true"`, symmetric with iCloud Backup) | Only the user's unlocked device and their device-lock-protected OS backup | Simple, zero-friction continuity when switching phones, with no custom database passphrase or Drive OAuth maintenance |
| **Portable manual export** *(kept permanently)* | Encrypted `.tempo` file (`BACKUP_FORMAT.md`, AES-256-GCM under a user-chosen passphrase) | Only someone with the export passphrase | OS-independent backup & portability (compatible with `GET /v1/account/export` and user-chosen storage such as Proton Drive or Nextcloud) |
| **2. Tempo Cloud** *(opt-in, EU servers)* | TLS 1.3 in transit + provider-managed encryption at rest in EU/EEA (`docs/design/backend-hosting.md`). **Explicitly NOT E2EE.** | Shared-list members and the Tempo backend service | Collaborative shared lists (2.0) and optional multiplatform full sync (3.0) |

### Key simplifications decided for v1.22

- **Retire SQLCipher** via a safe, crash-tolerant one-time reverse migration (the inverse of
  `DatabaseEncryptionMigrator`) so Android Auto Backup can protect and restore `tempo_database`
  using the OS's own E2EE backup (`disableIfNoEncryptionCapabilities="true"`).
- **Retire scheduled Google Drive Backup (`#565`)**, removing the ongoing Google OAuth verification
  burden, Android-only coupling, and duplicate passphrase/key lifecycle.
- **Keep Block Store E2EE strictly for the optional Tempo cloud account credential** (remove the
  opt-in Drive backup passphrase toggle once Drive Backup is retired).
- **Keep manual encrypted `.tempo` export/import** unchanged — zero server or OAuth overhead, full
  user control, and aligned with the cloud export format.

---

## 3. AI Privacy & Architecture Posture

Tempo adopts **on-device and OS-delegated AI first**, with **zero Tempo AI servers in 2.x**:

1. **OS-level assistant delegation (`#477`):** Android `AppFunctions` (and future iOS `App Intents`)
   let the user invoke Tempo actions through their OS assistant using explicit, user-triggered
   schemas rather than granting Tempo background access to a cloud LLM.
2. **On-device utilities:** Focused, optional features powered by **Gemini Nano** (`AICore` / ML
   Kit GenAI on Android; Apple Foundation Models on iOS later) — such as natural-language task
   capture, breaking a task into subtasks, and concise daily summaries.
3. **Graceful degradation:** Devices without on-device model support keep full core functionality
   with zero breakage, zero fallback uploads to third-party LLM APIs, and zero server inference cost.

---

## 4. Sequenced Release Roadmap

### v1.22 — Storage & Backend Foundation Cleanup
- Reverse-migrate SQLCipher → standard SQLite and enable E2EE-gated Android Auto Backup
  (`disableIfNoEncryptionCapabilities="true"`).
- Retire scheduled Google Drive Backup and close out the `#565` OAuth verification dependency; remove
  the Drive passphrase Block Store toggle while keeping manual `.tempo` export/import.
- Wire `backend/Main.kt` to `DatabaseBootstrap` and live account services (`#290`–`#293`) so the
  backend runs end-to-end against PostgreSQL.
- Update `docs/DB_ENCRYPTION.md`, `docs/design/sync-boundary.md`,
  `docs/design/privacy-and-data-protection.md`, `docs/design/privacy-policy-v2-draft.md`, and the
  Play Data Safety draft in the same PRs that ship these removals.

### 2.0 — Optional Shared Lists (`#275` + Phase 5)
- Complete `#275`: OpenAPI sync v1 contract (`#31`), pull/push endpoints (`#296`), contract tests
  (`#297`), Android sync engine (`#294`), sync settings UI (`#295`), and reconcile `#282` with
  `PendingChangeDao` (`#546`).
- Deliver Phase 5: shared-list ownership, membership roles, and expiring/revocable invite links.
- Only explicitly shared categories leave the device for Tempo's EU servers; unshared data stays
  local and protected by OS backup.

### 2.1 — Differentiation with Zero Server Cost
- **`#324` Spaces:** switchable contexts above categories for cleaner separation of life areas.
- **`#477` OS-level AI (`AppFunctions`):** expose core Tempo capabilities to Android assistants.
- **Focused on-device Gemini Nano helpers:** natural-language capture, task breakdown, and daily
  summary with graceful fallback on unsupported devices.

### 3.0 — Multiplatform Continuity & Sustainability
- **`#276` Full Account Sync:** mergeable habit completion history, chains, settings, FCM change
  notifications, and realtime sync push.
- **Native clients:** iOS (`#6`, symmetric with iOS Data Protection, iCloud Backup, App Intents, and
  Foundation Models) and Web (`#7`).
- **Sustainability:** optional Pro tier to fund hosted backend sync and realtime infrastructure,
  while keeping the local app, OS E2EE backup, `.tempo` export, and on-device AI free and ad-free.

---

## 5. Tracking Note

GitHub issues and milestones for the v1.22 cleanup tasks (SQLCipher → Auto Backup E2EE, Google Drive
Backup retirement, and `backend/Main.kt` DB bootstrap wiring) will be created and reconciled after
the `#274` PR stack (`#623`–`#628`) is merged.
