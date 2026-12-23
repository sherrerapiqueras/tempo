## REMOVED Requirements

### Requirement: Restore is offered during onboarding and in Settings
**Reason**: Scheduled Google Drive backup and restore are retired in #637.
**Migration**: Restore manually from an exported `.tempo` file in Settings › Backup › Import.

### Requirement: Restoring onto existing data is a choice
**Reason**: Google Drive restore is retired in #637; manual `.tempo` import keeps the Merge/Replace choice.
**Migration**: Use Settings › Backup › Import.

### Requirement: The backup passphrase decrypts the restore
**Reason**: Google Drive restore is retired in #637; manual `.tempo` import still decrypts with the export passphrase.
**Migration**: Use Settings › Backup › Import.

### Requirement: Failures are specific and harmless
**Reason**: Google Drive restore is retired in #637.
**Migration**: Use Settings › Backup › Import.

### Requirement: Offer to keep backing up
**Reason**: Scheduled Google Drive backup is retired in #637.
**Migration**: None required.
