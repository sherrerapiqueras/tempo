# Tasks

- [x] 1. Create OpenSpec proposal, design, delta spec, and task list for `refactor-638-sqlite-os-auto-backup`.
- [x] 2. Extend `DbPassphraseProvider` / `KeystoreDbPassphraseProvider` with `getExistingPassphrase()` and `clearPassphrase()`, and update `FakeDbPassphraseProvider`.
- [x] 3. Update `SqlCipherFileSwap` with `-journal` sidecar cleanup, `deleteWithSidecars`, `restoreIfMissing`, rollback on failed second rename, and drop unused `verifyEncrypted` SQLCipher dependency.
- [x] 4. Implement `DatabaseDecryptionMigrator` (fast path skipping SQLCipher & Keystore, crash recovery, stale temp cleanup, strict existing passphrase check, `kdf_iter` probe order with fallback, `PRAGMA wal_checkpoint(FULL)`, bound `ATTACH DATABASE`, `sqlcipher_export`, explicit `user_version` copy, header + `quick_check` + `user_version > 0` verification, atomic swap, best-effort cleanup).
- [x] 5. Update `TempoDatabase.kt`, `DatabaseModule.kt`, `TempoApp.kt`, `MainActivity.kt`, and `DatabaseWarmupSignal.kt`; remove eager `System.loadLibrary("sqlcipher")` and `DbKdfIterMarker.write(...)`; delete dead `DatabaseEncryptionMigrator.kt`, `KdfIterRekeyer.kt`, and obsolete SQLCipher-only tests; clean up `DefaultCategorySeedingTest.kt`.
- [x] 6. Update `app/src/main/res/xml/data_extraction_rules.xml` (`disableIfNoEncryptionCapabilities="true"`, allow `tempo_database*` and `attachments/`, keep secret/legacy/debug prefs excluded) and update `app/src/main/res/xml/backup_rules.xml` comment (keep API 24–30 exclusions).
- [x] 7. Add JVM unit tests (`DatabaseDecryptionMigratorTest`, `SqlCipherFileSwapTest`) and instrumented tests (`DatabaseDecryptionMigratorInstrumentedTest`, plus new `KeystoreDbPassphraseProviderTest` cases).
- [x] 8. Update docs (`docs/DB_ENCRYPTION.md`, `docs/design/sync-boundary.md`, `docs/design/privacy-and-data-protection.md`, `docs/agents/TECH_STACK.md`, `docs/README.md`) referencing `#642` for future `sqlcipher-android` removal.
- [x] 9. Verify `app/detekt-baseline.xml` count is <= 155 and prune any entries for deleted files (none present; count remains 155).
- [x] 10. Run `:app:ktlintFormat`, `:app:ktlintCheck`, `:app:detekt`, `:app:lintDebug`, `:app:testDebugUnitTest`, `:app:koverVerifyDebug`, `:app:validateDebugScreenshotTest`, and `:app:compileDebugAndroidTestKotlin`.
- [x] 11. Self-review diff against `2643532` and fix any real findings (fixed `NULL, NULL` for nullable `priority`/`periodicity` in WAL instrumented test).
- [x] 12. Validate OpenSpec change, archive `refactor-638-sqlite-os-auto-backup` into `openspec/changes/archive/`, commit, push, and open PR targeting `refactor/637-retire-drive-backup`.
