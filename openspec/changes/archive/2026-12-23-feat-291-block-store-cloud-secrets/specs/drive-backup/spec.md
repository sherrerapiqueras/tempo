## ADDED Requirements

### Requirement: Opt-in Drive backup passphrase transfer via E2EE Block Store
Drive Backup SHALL keep the zero-knowledge backup passphrase model as the default. When `FeatureFlag.CLOUD_ACCOUNT` is enabled, Drive Backup settings SHALL offer an opt-in toggle ("Save backup passphrase for device transfer"), **OFF by default**, that additionally mirrors the passphrase to E2EE Block Store under `tempo_drive_backup_passphrase_v1`. Only the boolean opt-in preference is stored in `drive_backup_prefs`, never the passphrase itself.

#### Scenario: Default behavior never writes passphrase to Block Store
- **WHEN** Drive backup is enabled or its passphrase is changed with the transfer toggle OFF (the default)
- **THEN** the passphrase is stored only in `KeystoreBackupPassphraseStore` and `tempo_drive_backup_passphrase_v1` is not written to Block Store

#### Scenario: Opting in mirrors passphrase only when E2EE is available
- **WHEN** the user toggles passphrase transfer ON while `isEndToEndEncryptionAvailable()` returns `true` and a local passphrase exists
- **THEN** the passphrase is saved to Block Store under `tempo_drive_backup_passphrase_v1` with `shouldBackupToCloud(true)` and subsequent passphrase changes mirror to Block Store

#### Scenario: Toggling off or disabling Drive backup deletes transferred passphrase
- **WHEN** the user toggles passphrase transfer OFF or turns Drive backup off
- **THEN** `tempo_drive_backup_passphrase_v1` is deleted from Block Store and the opt-in preference is set to `false`

#### Scenario: E2EE unavailable disables the toggle with explanation
- **WHEN** `FeatureFlag.CLOUD_ACCOUNT` is enabled and `transferProtectionStatus` is `LOCAL_ONLY_NO_DEVICE_LOCK` or `UNAVAILABLE`
- **THEN** the passphrase transfer toggle is disabled and explains why E2EE device transfer is unavailable
