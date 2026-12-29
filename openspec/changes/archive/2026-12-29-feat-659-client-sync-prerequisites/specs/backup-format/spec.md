## ADDED Requirements

### Requirement: Backup v2 carries optional fractional rank and spawnEpoch additively
Manual `schemaVersion = 2` backup exports SHALL include optional `rank` on categories, task sections, and tasks, and `spawnEpoch` on tasks, while continuing to emit dense integer `sortOrder` for backward compatibility. Imports SHALL honor `rank` when present and derive evenly spaced `rank` keys from `sortOrder ASC, id ASC` when importing older v1 or v2 files that omit `rank`.

#### Scenario: Round-trip export and import preserves rank and spawnEpoch
- **WHEN** a v19 database exports a v2 backup and imports it on a fresh install
- **THEN** exported categories, sections, and tasks carry both `rank` and `sortOrder`, tasks carry `spawnEpoch`, and import restores those values faithfully

#### Scenario: Legacy backup without rank imports in prior sortOrder order
- **WHEN** a user imports an older v1 or v2 backup lacking `rank` and `spawnEpoch`
- **THEN** import succeeds, derives strictly increasing base-62 `rank` keys from `sortOrder ASC, id ASC`, and defaults `spawnEpoch` to `0`
