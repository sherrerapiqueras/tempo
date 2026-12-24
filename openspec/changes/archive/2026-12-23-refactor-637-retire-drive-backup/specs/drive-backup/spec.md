## REMOVED Requirements

### Requirement: Turning on Drive backup
**Reason**: Scheduled Google Drive backup is retired in #637 in favor of OS-delegated device backup/transfer and manual encrypted `.tempo` export/import.
**Migration**: Users back up and transfer manually via Settings › Backup › Export/Import (`.tempo`).

### Requirement: Scheduled backups
**Reason**: Scheduled Google Drive backup is retired in #637.
**Migration**: Use manual encrypted `.tempo` export/import.

### Requirement: Backups are encrypted with the backup passphrase
**Reason**: Scheduled Google Drive backup is retired in #637; manual `.tempo` exports keep passphrase-based AES-256-GCM encryption.
**Migration**: Manual `.tempo` export/import remains unchanged.

### Requirement: Retention
**Reason**: Scheduled Google Drive backup is retired in #637.
**Migration**: None required.

### Requirement: Honest status
**Reason**: Scheduled Google Drive backup is retired in #637.
**Migration**: None required.

### Requirement: Actionable failures
**Reason**: Scheduled Google Drive backup is retired in #637.
**Migration**: None required.

### Requirement: Turning off
**Reason**: Scheduled Google Drive backup is retired in #637.
**Migration**: None required.

### Requirement: Changing the passphrase
**Reason**: Scheduled Google Drive backup is retired in #637.
**Migration**: None required.

### Requirement: Drive backup can be withheld from a build
**Reason**: Scheduled Google Drive backup and `FeatureFlag.DRIVE_BACKUP` are retired in #637.
**Migration**: Feature code and flag removed completely.
