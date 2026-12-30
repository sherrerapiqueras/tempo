## REMOVED Requirements

### Requirement: Settings architecture exception is documented
**Reason**: Retired in #295 after Settings gained multi-repository cloud and sync orchestration. Settings is now promoted to the standard Clean Architecture structure with `features/settings/domain/`.
**Migration**: Follow `Settings follows standard Clean Architecture layering` below and the updated Settings guidance in `AGENTS.md`.

## ADDED Requirements

### Requirement: Settings follows standard Clean Architecture layering
Settings SHALL follow the standard Clean Architecture structure with a dedicated pure-Kotlin `features/settings/domain/` layer (models, domain repository ports, and use cases), keeping `SettingsViewModel` free of direct repository or scheduler dependencies and documenting the retired D3 exception in `AGENTS.md`.

#### Scenario: AGENTS guidance reflects Settings promotion to Clean Architecture
- **WHEN** architecture guidance is reviewed in `AGENTS.md`
- **THEN** Settings is documented as following the standard `features/settings/domain/` layering (retiring the D3 thin exception as of #295)
