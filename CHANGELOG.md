# Changelog

## [1.29.0](https://github.com/sherrerapiqueras/tempo/compare/v1.28.0...v1.29.0) (2026-12-30)


### Features

* **#298:** implement category ownership and membership model ([#706](https://github.com/sherrerapiqueras/tempo/issues/706)) ([5aad217](https://github.com/sherrerapiqueras/tempo/commit/5aad21763833e0adb6e99ea3698c3624d03efc9f)), refs [#298](https://github.com/sherrerapiqueras/tempo/issues/298)

## [1.28.0](https://github.com/sherrerapiqueras/tempo/compare/v1.27.2...v1.28.0) (2026-12-30)


### Features

* **#294:** implement Android sync engine ([#692](https://github.com/sherrerapiqueras/tempo/issues/692)) ([e961ac4](https://github.com/sherrerapiqueras/tempo/commit/e961ac48aed57ab191616052971c894174bff911)), refs [#294](https://github.com/sherrerapiqueras/tempo/issues/294)
* **#295:** implement cloud sync settings and account management UI ([#695](https://github.com/sherrerapiqueras/tempo/issues/695)) ([e866455](https://github.com/sherrerapiqueras/tempo/commit/e866455045595fc0ac3b1cacf68c1db95f7ce6b8)), refs [#295](https://github.com/sherrerapiqueras/tempo/issues/295)
* **#659:** add client sync prerequisites (rank, spawnEpoch, post-sync undo) ([#689](https://github.com/sherrerapiqueras/tempo/issues/689)) ([0369e61](https://github.com/sherrerapiqueras/tempo/commit/0369e613b5a84f3a90e632f8aaa33c132258a490)), refs [#659](https://github.com/sherrerapiqueras/tempo/issues/659)
* **#696:** cache cloud account metadata for offline resilience ([#699](https://github.com/sherrerapiqueras/tempo/issues/699)) ([ae8e45e](https://github.com/sherrerapiqueras/tempo/commit/ae8e45e6b312a27da6723693fb872430d9fb6777)), refs [#696](https://github.com/sherrerapiqueras/tempo/issues/696)
* **#697:** add cloud network activity history and sanitized raw log viewer ([#700](https://github.com/sherrerapiqueras/tempo/issues/700)) ([4cb46d4](https://github.com/sherrerapiqueras/tempo/commit/4cb46d4d12bf61039dc3338719f708e638b9769e)), refs [#697](https://github.com/sherrerapiqueras/tempo/issues/697)
* **#702:** sort unplanned tasks in planning sheet by priority ([#703](https://github.com/sherrerapiqueras/tempo/issues/703)) ([cf2d9eb](https://github.com/sherrerapiqueras/tempo/commit/cf2d9eb2ba7ee8cfe561112bbcc1236fe1830ff7)), refs [#702](https://github.com/sherrerapiqueras/tempo/issues/702)


### Bug Fixes

* prevent awkward wrapping and dead space in recovering streak pill ([#705](https://github.com/sherrerapiqueras/tempo/issues/705)) ([95773f3](https://github.com/sherrerapiqueras/tempo/commit/95773f37cf56c8b82fc6ca57d848c49e7a06d652))

## [1.27.2](https://github.com/sherrerapiqueras/tempo/compare/v1.27.1...v1.27.2) (2026-12-28)


### Performance Improvements

* add Baseline and Startup Profiles and release Macrobenchmark ([#680](https://github.com/sherrerapiqueras/tempo/issues/680)) ([70a3742](https://github.com/sherrerapiqueras/tempo/commit/70a3742fda21924bbb063801a9fbe94037548329))
* optimize Compose recomposition, lazy layouts, and animations ([#674](https://github.com/sherrerapiqueras/tempo/issues/674)) ([a7c0fe8](https://github.com/sherrerapiqueras/tempo/commit/a7c0fe8a7646eb8ca1ec6cafdabd5459175723cd))
* optimize glass rendering, editors, navigation, and core UI ([#672](https://github.com/sherrerapiqueras/tempo/issues/672)) ([20c67d4](https://github.com/sherrerapiqueras/tempo/commit/20c67d43628c82664202d47f70be6dbdab091ce1))
* optimize Room queries, indices, repositories, and backup parsing ([#673](https://github.com/sherrerapiqueras/tempo/issues/673)) ([2844f1f](https://github.com/sherrerapiqueras/tempo/commit/2844f1f65173db1fb441db74ec5429410d126361))
* optimize startup, ViewModel flows, DateTimeFormatter, and widget updates ([#675](https://github.com/sherrerapiqueras/tempo/issues/675)) ([1f0e320](https://github.com/sherrerapiqueras/tempo/commit/1f0e320dfb915afc6fd7551f91ec661908e00884))

## [1.27.1](https://github.com/sherrerapiqueras/tempo/compare/v1.27.0...v1.27.1) (2026-12-28)


### Bug Fixes

* **#667:** allow cooperative scroll-and-drag dismissal in modal sheets ([#676](https://github.com/sherrerapiqueras/tempo/issues/676)) ([7625490](https://github.com/sherrerapiqueras/tempo/commit/7625490b1afa695487a3ca50e6a675de5993df55)), refs [#667](https://github.com/sherrerapiqueras/tempo/issues/667)

## [1.27.0](https://github.com/sherrerapiqueras/tempo/compare/v1.26.0...v1.27.0) (2026-12-28)


### Features

* **#663:** collapsible organize metadata section above subtasks ([#669](https://github.com/sherrerapiqueras/tempo/issues/669)) ([0910330](https://github.com/sherrerapiqueras/tempo/commit/0910330dc7109e3d6eb65d83b2d33d79120ebbdf)), refs [#663](https://github.com/sherrerapiqueras/tempo/issues/663)

## [1.26.0](https://github.com/sherrerapiqueras/tempo/compare/v1.25.0...v1.26.0) (2026-12-28)


### Features

* **#661:** manage habit chain items inside HabitChain bottom sheet ([#665](https://github.com/sherrerapiqueras/tempo/issues/665)) ([a926a2c](https://github.com/sherrerapiqueras/tempo/commit/a926a2ccb8a869e068fe39d6f9b511ed69a84e61)), refs [#661](https://github.com/sherrerapiqueras/tempo/issues/661)

## [1.25.0](https://github.com/sherrerapiqueras/tempo/compare/v1.24.0...v1.25.0) (2026-12-28)


### Features

* **#633:** manage subtasks inside task bottom sheet ([#662](https://github.com/sherrerapiqueras/tempo/issues/662)) ([2feff80](https://github.com/sherrerapiqueras/tempo/commit/2feff80ff09daa1e17bd5aae2fc0316e58011234)), refs [#633](https://github.com/sherrerapiqueras/tempo/issues/633)

## [1.24.0](https://github.com/sherrerapiqueras/tempo/compare/v1.23.0...v1.24.0) (2026-12-24)


### Features

* **#629:** default to today when reselecting Routines tab ([#657](https://github.com/sherrerapiqueras/tempo/issues/657)) ([8720f44](https://github.com/sherrerapiqueras/tempo/commit/8720f44b0706c8fea2422a0800e66f671f2be0fb)), refs [#629](https://github.com/sherrerapiqueras/tempo/issues/629)
* **#630:** animate navPill with elastic moving indicator ([#658](https://github.com/sherrerapiqueras/tempo/issues/658)) ([72368fe](https://github.com/sherrerapiqueras/tempo/commit/72368fedef15a8dfd001ab727c6f843aecdf8e7c)), refs [#630](https://github.com/sherrerapiqueras/tempo/issues/630)


### Bug Fixes

* **#631:** place cursor at end when renaming a section ([#652](https://github.com/sherrerapiqueras/tempo/issues/652)) ([845d999](https://github.com/sherrerapiqueras/tempo/commit/845d99961dec7e213450f191af182284deb80438)), refs [#631](https://github.com/sherrerapiqueras/tempo/issues/631)

## [1.23.0](https://github.com/sherrerapiqueras/tempo/compare/v1.22.0...v1.23.0) (2026-12-23)


### Features

* Export local backups as plain JSON without requiring a passphrase, with strict pre-import validation and continued support for legacy encrypted Tempo backup files ([#647](https://github.com/sherrerapiqueras/tempo/issues/647)) ([53e5c2b](https://github.com/sherrerapiqueras/tempo/commit/53e5c2b7e83be74a9cdfe367bcdc82f365519444))
* Enable automatic end-to-end encrypted Android Auto Backup for local data when switching devices ([#643](https://github.com/sherrerapiqueras/tempo/issues/643)) ([b880940](https://github.com/sherrerapiqueras/tempo/commit/b880940ad4c5d04b8f5f2a08e2e7175e557a53af))

## [1.22.0](https://github.com/sherrerapiqueras/tempo/compare/v1.21.0...v1.22.0) (2026-12-20)


### Features

* **#597:** share task in text format ([#601](https://github.com/sherrerapiqueras/tempo/issues/601)) ([dbeec38](https://github.com/sherrerapiqueras/tempo/commit/dbeec38811bf355a37afc04187c613dcabfce4ef)), refs [#597](https://github.com/sherrerapiqueras/tempo/issues/597)


### Bug Fixes

* **#595:** start task list at the top when switching categories ([#599](https://github.com/sherrerapiqueras/tempo/issues/599)) ([e48cad2](https://github.com/sherrerapiqueras/tempo/commit/e48cad2907970eb0f04edb6bc1add608508b1e2b)), refs [#595](https://github.com/sherrerapiqueras/tempo/issues/595)

## [1.21.0](https://github.com/sherrerapiqueras/tempo/compare/v1.20.0...v1.21.0) (2026-11-22)


### Features

* **#283:** backup format v2 keyed on stable identifiers ([#544](https://github.com/sherrerapiqueras/tempo/issues/544)) ([87ebb5e](https://github.com/sherrerapiqueras/tempo/commit/87ebb5eb00b32e41f65998717b0e40ad24a23df9))
* **#306:** scheduled automatic backup to Google Drive ([#552](https://github.com/sherrerapiqueras/tempo/issues/552)) ([e6446f0](https://github.com/sherrerapiqueras/tempo/commit/e6446f050cae633ed01e76ebf6a9173c66e655f3))
* **#307:** restore from a Google Drive backup in onboarding and Settings ([#554](https://github.com/sherrerapiqueras/tempo/issues/554)) ([64ceb88](https://github.com/sherrerapiqueras/tempo/commit/64ceb88cbb1254cc7f5003aa234e4e0f10e07654))
* **#30:** add sync-safe identifiers and merge metadata to core entities ([#540](https://github.com/sherrerapiqueras/tempo/issues/540)) ([7788bb5](https://github.com/sherrerapiqueras/tempo/commit/7788bb5cbfc8b117558cf9066a6a158c12328906))
* **#546:** journal local mutations for later replay ([#547](https://github.com/sherrerapiqueras/tempo/issues/547)) ([1efed14](https://github.com/sherrerapiqueras/tempo/commit/1efed14363df2374feba87c608a7f938fe101578))
* **#565:** hide Google Drive backup in release builds until OAuth is live ([#579](https://github.com/sherrerapiqueras/tempo/issues/579)) ([baf4a04](https://github.com/sherrerapiqueras/tempo/commit/baf4a041e65f2669336162171a3395477c5eacf3))
* link the privacy policy from Settings ([#570](https://github.com/sherrerapiqueras/tempo/issues/570)) ([d5caae6](https://github.com/sherrerapiqueras/tempo/commit/d5caae6496d4b75291eb83d11a7bd92234038049))
* rebuild the home-screen widget as Today, in Tempo's style ([#574](https://github.com/sherrerapiqueras/tempo/issues/574)) ([2b211af](https://github.com/sherrerapiqueras/tempo/commit/2b211af4534f58f49fbdc251c2643681e9819485))


### Bug Fixes

* a replace import restores daily focus history in the same transaction ([#556](https://github.com/sherrerapiqueras/tempo/issues/556)) ([4162b51](https://github.com/sherrerapiqueras/tempo/commit/4162b513bb298900cc67dbb1438660e406066b53))
* keep the home screen hidden while Settings switches pages ([#561](https://github.com/sherrerapiqueras/tempo/issues/561)) ([37e8131](https://github.com/sherrerapiqueras/tempo/commit/37e81310f11864808e17d23e2a5a6814f6732a8e))
* re-arm reminders when exact alarm access is granted ([#568](https://github.com/sherrerapiqueras/tempo/issues/568)) ([e03fdde](https://github.com/sherrerapiqueras/tempo/commit/e03fdde23932d3817b086ecc8b9ac3f7ad94767b))
* say "1 minute" for one-minute focus sessions ([#569](https://github.com/sherrerapiqueras/tempo/issues/569)) ([a2c8fff](https://github.com/sherrerapiqueras/tempo/commit/a2c8fff16e8533a76d2ca66fd7ed3205894ddd31))
* stop background broadcast work from crashing the app ([#567](https://github.com/sherrerapiqueras/tempo/issues/567)) ([2151a05](https://github.com/sherrerapiqueras/tempo/commit/2151a05eaf3588fe04575ce1e5e3b05014638b53))

## [1.20.0](https://github.com/sherrerapiqueras/tempo/compare/v1.19.2...v1.20.0) (2026-11-15)


### Features

* **#517:** saved focus sessions as their own entity ([#532](https://github.com/sherrerapiqueras/tempo/issues/532)) ([98ff1c1](https://github.com/sherrerapiqueras/tempo/commit/98ff1c183c117f6bf5a66b2b7a89e268a4916d6a))
* **#523:** pin editor sheet footer above the keyboard ([#533](https://github.com/sherrerapiqueras/tempo/issues/533)) ([e7bc90f](https://github.com/sherrerapiqueras/tempo/commit/e7bc90fd0289e779261c92e93560c658d9240962))


### Bug Fixes

* ensure the default Inbox category always exists ([#535](https://github.com/sherrerapiqueras/tempo/issues/535)) ([af22442](https://github.com/sherrerapiqueras/tempo/commit/af22442e9b8116ee0f1bb3676b0622a10815e641))

## [1.19.2](https://github.com/sherrerapiqueras/tempo/compare/v1.19.1...v1.19.2) (2026-11-02)


### Bug Fixes

* unify horizontal spacing across sheets, cards and lists ([#525](https://github.com/sherrerapiqueras/tempo/issues/525)) ([17e2a45](https://github.com/sherrerapiqueras/tempo/commit/17e2a457c50b7f246dc98b96348a45753433df2b))

## [1.19.1](https://github.com/sherrerapiqueras/tempo/compare/v1.19.0...v1.19.1) (2026-11-02)


### Bug Fixes

* **#518:** align the editor sheets and give them Material spacing ([#519](https://github.com/sherrerapiqueras/tempo/issues/519)) ([df2f11a](https://github.com/sherrerapiqueras/tempo/commit/df2f11a91a6bbcc8a8f07a50a3c60c32bc60e389))
* handle title paste, errors and spacing edge cases ([#521](https://github.com/sherrerapiqueras/tempo/issues/521)) ([501927f](https://github.com/sherrerapiqueras/tempo/commit/501927ffa779b74e798cb83a9b14fed927fd25cc))
* move title overflow at a word boundary ([#520](https://github.com/sherrerapiqueras/tempo/issues/520)) ([9676a06](https://github.com/sherrerapiqueras/tempo/commit/9676a06d491ee94bc1f028188d9997cf7ce494a3))
* remove the title's automatic move to the description ([#524](https://github.com/sherrerapiqueras/tempo/issues/524)) ([0da6c79](https://github.com/sherrerapiqueras/tempo/commit/0da6c79b4910c3ee4ce7aa3f41ebffac94e5ca6b))

## [1.19.0](https://github.com/sherrerapiqueras/tempo/compare/v1.18.2...v1.19.0) (2026-11-02)


### Features

* **#509:** add an end date to repeating tasks ([#515](https://github.com/sherrerapiqueras/tempo/issues/515)) ([1ae5955](https://github.com/sherrerapiqueras/tempo/commit/1ae5955d5a501b4bd679d19d120a49a8752dd183))


### Bug Fixes

* **#502:** dock the Focus task editor and session on large windows ([#505](https://github.com/sherrerapiqueras/tempo/issues/505)) ([48731b5](https://github.com/sherrerapiqueras/tempo/commit/48731b5880ba67648762dec20340215759457705))
* **#510:** keep the Tasks list in one column when a category has sections ([#511](https://github.com/sherrerapiqueras/tempo/issues/511)) ([dcbf07a](https://github.com/sherrerapiqueras/tempo/commit/dcbf07a8e78de8040338159a7f29b3c26339b466))
* **#513:** keep the splash and window background on the app's theme ([#514](https://github.com/sherrerapiqueras/tempo/issues/514)) ([402aa0f](https://github.com/sherrerapiqueras/tempo/commit/402aa0f332da25576ec6bccd7e0a5a74371abe96))

## [1.18.2](https://github.com/sherrerapiqueras/tempo/compare/v1.18.1...v1.18.2) (2026-10-30)


### Bug Fixes

* **#501:** keep the screen in place when an editor docks ([#503](https://github.com/sherrerapiqueras/tempo/issues/503)) ([ccbae62](https://github.com/sherrerapiqueras/tempo/commit/ccbae622baf5e5e41458264175209b363c353626))

## [1.18.1](https://github.com/mandrecode/tempo/compare/v1.18.0...v1.18.1) (2026-10-28)


### Bug Fixes

* keep the rail title clear of the desktop caption bar ([#497](https://github.com/mandrecode/tempo/issues/497)) ([2c416aa](https://github.com/mandrecode/tempo/commit/2c416aafa8b384f205b7ea055913feb7b2303514))

## [1.18.0](https://github.com/mandrecode/tempo/compare/v1.17.0...v1.18.0) (2026-10-27)


### Features

* **#423:** glassmorphism UI with a theme-derived glass material ([#465](https://github.com/mandrecode/tempo/issues/465)) ([72be9a3](https://github.com/mandrecode/tempo/commit/72be9a39ad48471000813bf9d1e3524c460f4936))
* **#474:** carry the routines timeline line across the gaps between items ([#489](https://github.com/mandrecode/tempo/issues/489)) ([4c47ae5](https://github.com/mandrecode/tempo/commit/4c47ae5bb0a666d712aeb7cdc8a9003ef1ffd62b))
* **#475:** add a light haptic tick to nav bar taps ([#487](https://github.com/mandrecode/tempo/issues/487)) ([a0d6251](https://github.com/mandrecode/tempo/commit/a0d6251b90d47eee756eac82927a1c2efde264cb))
* **#476:** remove the default-tab and enable/disable-tabs options ([#491](https://github.com/mandrecode/tempo/issues/491)) ([35d4a2b](https://github.com/mandrecode/tempo/commit/35d4a2b09ef38dd12ce541aefa34228d12460eac))
* **#482:** remove the in-app what's new sheet ([#483](https://github.com/mandrecode/tempo/issues/483)) ([0e4bf7f](https://github.com/mandrecode/tempo/commit/0e4bf7f0551f5fcaaef0ddc0c670d316dfdf4059))


### Bug Fixes

* **#470,#471:** even out section header actions and lift reorder cards ([#486](https://github.com/mandrecode/tempo/issues/486)) ([7023077](https://github.com/mandrecode/tempo/commit/7023077ce56f3c59576d54757e6d74895d75d9d0))
* **#472:** give attachment rows the tonal fill of the editor's added items ([#485](https://github.com/mandrecode/tempo/issues/485)) ([5f0dcbc](https://github.com/mandrecode/tempo/commit/5f0dcbc86125d1c8036005740422f13164d5ec55))
* **#473:** make the backdrop blur follow a dragged sheet without lag ([#484](https://github.com/mandrecode/tempo/issues/484)) ([48adb38](https://github.com/mandrecode/tempo/commit/48adb38802992f0aac02b8f0f5d1e92682181bd4))
* address code-review findings on the stack ([#495](https://github.com/mandrecode/tempo/issues/495)) ([7e8c080](https://github.com/mandrecode/tempo/commit/7e8c080fd81961eb20c7f95a4e9bf22ad459c9b5))

## [1.17.0](https://github.com/mandrecode/tempo/compare/v1.16.2...v1.17.0) (2026-10-27)


### Features

* **#61:** task sections within categories ([#464](https://github.com/mandrecode/tempo/issues/464)) ([9852587](https://github.com/mandrecode/tempo/commit/98525870797d7a7e9ff49398959c75d659c12a21))
* connected card groups, Android-sized settings rows and a labelled selected tab ([#466](https://github.com/mandrecode/tempo/issues/466)) ([d6cc1a5](https://github.com/mandrecode/tempo/commit/d6cc1a5bc2a852a9bef8d0d42e679fb0e6a59c48))

## [1.16.2](https://github.com/mandrecode/tempo/compare/v1.16.1...v1.16.2) (2026-10-27)


### Bug Fixes

* **#461:** let back reach the task sheet once the keyboard is closed ([#462](https://github.com/mandrecode/tempo/issues/462)) ([1cb4402](https://github.com/mandrecode/tempo/commit/1cb44021e7f915100f3ffd0287193fc7449347d3))

## [1.16.1](https://github.com/mandrecode/tempo/compare/v1.16.0...v1.16.1) (2026-10-26)


### Bug Fixes

* smooth the docked editor seams on large windows ([#459](https://github.com/mandrecode/tempo/issues/459)) ([8639229](https://github.com/mandrecode/tempo/commit/8639229bbd89b33834f5a1b6084da73779b6b31b))

## [1.16.0](https://github.com/mandrecode/tempo/compare/v1.15.0...v1.16.0) (2026-10-25)


### Features

* **#115:** pick repeat days with alarm-style weekday toggles ([#445](https://github.com/mandrecode/tempo/issues/445)) ([9913e71](https://github.com/mandrecode/tempo/commit/9913e7143d3e26004141629c23c15686e16c8a4c))
* **#163:** use the official window width classes and glide between layouts ([#449](https://github.com/mandrecode/tempo/issues/449)) ([fdbb471](https://github.com/mandrecode/tempo/commit/fdbb471be6c9586ffdbd3bfe8b8c4dbf070b453a))
* **#335:** show the Routines week as a connected button group ([#446](https://github.com/mandrecode/tempo/issues/446)) ([408d71c](https://github.com/mandrecode/tempo/commit/408d71cd5010c599aae6be7a19d12b09eab17a83))
* **#336:** use connected button groups for the editors' selectors ([#447](https://github.com/mandrecode/tempo/issues/447)) ([1cee3a2](https://github.com/mandrecode/tempo/commit/1cee3a2be3550c0cac34ac9f64914ea4c9f98a4d))
* **#380:** attach files to tasks ([#444](https://github.com/mandrecode/tempo/issues/444)) ([9dd36ac](https://github.com/mandrecode/tempo/commit/9dd36ac659aa2dbffc1035056e1918e5d7fad455))
* **#434:** keep the add-task button on the Focus tab ([#443](https://github.com/mandrecode/tempo/issues/443)) ([9cc348a](https://github.com/mandrecode/tempo/commit/9cc348a3c09a5682e5dd704bdd283af52d582635))
* **#440:** move the Focus tab to the centre of the navigation bar ([#448](https://github.com/mandrecode/tempo/issues/448)) ([6e1c34e](https://github.com/mandrecode/tempo/commit/6e1c34ea3ca373cab9fbe401efc1a31d356365a0))
* **#452:** show the default category when the open Tasks tab is tapped ([#455](https://github.com/mandrecode/tempo/issues/455)) ([3a72c30](https://github.com/mandrecode/tempo/commit/3a72c3006855f204b937632b6f6f9a0e0f834602))
* **#454:** compact habit rows and always-open habit chains ([#456](https://github.com/mandrecode/tempo/issues/456)) ([00c3c73](https://github.com/mandrecode/tempo/commit/00c3c73891aa31913be37b3399230cfb6891fdc4))


### Bug Fixes

* **#397:** route task sheet back from explicit editor focus ([#439](https://github.com/mandrecode/tempo/issues/439)) ([ae5d652](https://github.com/mandrecode/tempo/commit/ae5d65268236c6fcbc01537f3000df9b0623b387))
* **#437:** only announce reminders are active again to the screen that asked ([#442](https://github.com/mandrecode/tempo/issues/442)) ([8abac03](https://github.com/mandrecode/tempo/commit/8abac0354c846d7c4be907894f109426d9d156ea))
* **#438:** hold the loading indicator back so quick loads do not flash it ([#441](https://github.com/mandrecode/tempo/issues/441)) ([a924f14](https://github.com/mandrecode/tempo/commit/a924f14e0192ce03a69fb5f6f6c9efd3590e7208))

## [1.15.0](https://github.com/mandrecode/tempo/compare/v1.14.0...v1.15.0) (2026-10-24)


### Features

* **#351:** move clear completed into the completed separator row ([#436](https://github.com/mandrecode/tempo/issues/436)) ([8ced334](https://github.com/mandrecode/tempo/commit/8ced33458452b0cda5ff24f811413556ce017bc4))
* **#379:** add Start session action to task reminder notifications ([#432](https://github.com/mandrecode/tempo/issues/432)) ([59aaded](https://github.com/mandrecode/tempo/commit/59aaded7ce541586ccfa212db42f9972cd4deec5))
* **#422:** missing one day doesn't break your streak ([#430](https://github.com/mandrecode/tempo/issues/430)) ([e332eb0](https://github.com/mandrecode/tempo/commit/e332eb045760b1779c3c620b7c5ddb47704f4996))

## [1.14.0](https://github.com/mandrecode/tempo/compare/v1.13.5...v1.14.0) (2026-10-01)


### Features

* **#404:** make Focus a task-only view of the day ([#424](https://github.com/mandrecode/tempo/issues/424)) ([5f4df1c](https://github.com/mandrecode/tempo/commit/5f4df1ccdef0aad5a8c7541259ae70ae43392f0b))

## [1.13.5](https://github.com/mandrecode/tempo/compare/v1.13.4...v1.13.5) (2026-08-20)


### Bug Fixes

* **#393:** restore task sheet keyboard baseline ([#396](https://github.com/mandrecode/tempo/issues/396)) ([cc093a0](https://github.com/mandrecode/tempo/commit/cc093a0a9524139760f9e1cdc30e11fa563120d3))

## [1.13.4](https://github.com/mandrecode/tempo/compare/v1.13.3...v1.13.4) (2026-08-20)


### Bug Fixes

* **#393:** route task sheet back by gesture ([#394](https://github.com/mandrecode/tempo/issues/394)) ([ea072ce](https://github.com/mandrecode/tempo/commit/ea072cec04c13aaa27a28e5c186c1c9b3c32bb34))

## [1.13.3](https://github.com/mandrecode/tempo/compare/v1.13.2...v1.13.3) (2026-08-20)


### Bug Fixes

* **#229:** stabilize task sheet keyboard dismissal ([#388](https://github.com/mandrecode/tempo/issues/388)) ([54070af](https://github.com/mandrecode/tempo/commit/54070afa23f58810d28e91a8e455abcdd0b7aacf))

## [1.13.2](https://github.com/mandrecode/tempo/compare/v1.13.1...v1.13.2) (2026-08-20)


### Bug Fixes

* **#378:** refresh Focus habits after midnight ([#387](https://github.com/mandrecode/tempo/issues/387)) ([c90bfbe](https://github.com/mandrecode/tempo/commit/c90bfbe623b757f4160389fb429d509119f3ccf9))

## [1.13.1](https://github.com/mandrecode/tempo/compare/v1.13.0...v1.13.1) (2026-08-04)


### Bug Fixes

* **#372:** let a settling row slide rather than jump ([#374](https://github.com/mandrecode/tempo/issues/374)) ([e6a4f0f](https://github.com/mandrecode/tempo/commit/e6a4f0f8f88b4551024c3debbdbefec858c4519f))

## [1.13.0](https://github.com/mandrecode/tempo/compare/v1.12.0...v1.13.0) (2026-08-04)


### Features

* **#347:** plan undated tasks without leaving Focus ([#366](https://github.com/mandrecode/tempo/issues/366)) ([2b160f0](https://github.com/mandrecode/tempo/commit/2b160f088dc5b506a216ca000b851fdcfefaebc6))

## [1.12.0](https://github.com/mandrecode/tempo/compare/v1.11.1...v1.12.0) (2026-08-03)


### Features

* **#346:** break sort ties, and let tied tasks be dragged ([#360](https://github.com/mandrecode/tempo/issues/360)) ([d3e9a87](https://github.com/mandrecode/tempo/commit/d3e9a87699be54328a5353128dbafae6bb6a8646))


### Bug Fixes

* **#353:** put today ahead of overdue in Focus, and stop reminding about work already under way ([#364](https://github.com/mandrecode/tempo/issues/364)) ([6cf9579](https://github.com/mandrecode/tempo/commit/6cf95791fb477f50e9c7c06c8208d48fd78dddcf)), closes [#353](https://github.com/mandrecode/tempo/issues/353) [#354](https://github.com/mandrecode/tempo/issues/354) [#357](https://github.com/mandrecode/tempo/issues/357) [#358](https://github.com/mandrecode/tempo/issues/358) [#359](https://github.com/mandrecode/tempo/issues/359)
* **#355:** size the add action like the rest of the bar ([#362](https://github.com/mandrecode/tempo/issues/362)) ([9c76653](https://github.com/mandrecode/tempo/commit/9c7665300c208fa88952e43c92b7fd1dbf2597b0))
* subtask nesting depth in Focus, and the parent-cycle guard ([#365](https://github.com/mandrecode/tempo/issues/365)) ([800a1eb](https://github.com/mandrecode/tempo/commit/800a1ebdc343d7578606095020ac371636e420da))

## [1.11.1](https://github.com/mandrecode/tempo/compare/v1.11.0...v1.11.1) (2026-07-31)


### Bug Fixes

* **#343:** open habit chains from Focus, steady the bar, style the undated hand-off ([#348](https://github.com/mandrecode/tempo/issues/348)) ([2d33a8b](https://github.com/mandrecode/tempo/commit/2d33a8b6d5c51f536e9d4f9f22c668ed615b39b5))

## [1.11.0](https://github.com/mandrecode/tempo/compare/v1.10.0...v1.11.0) (2026-07-30)


### Features

* **#42:** add Focus — a third tab for today, with sessions ([#315](https://github.com/mandrecode/tempo/issues/315)) ([7d2a3b3](https://github.com/mandrecode/tempo/commit/7d2a3b3b91f1f6e144ea5325eb3e949ecbdc6650))

## [1.10.0](https://github.com/mandrecode/tempo/compare/v1.9.0...v1.10.0) (2026-07-28)


### Features

* **#182:** add settings entry that opens the Tempo repository ([#262](https://github.com/mandrecode/tempo/issues/262)) ([349d4be](https://github.com/mandrecode/tempo/commit/349d4be00dc2145325b2c0751ed68151ce538af1))

## [1.9.0](https://github.com/mandrecode/tempo/compare/v1.8.0...v1.9.0) (2026-07-28)


### Features

* **#257:** remind missed task reminders daily at a configurable time ([#259](https://github.com/mandrecode/tempo/issues/259)) ([e4b5713](https://github.com/mandrecode/tempo/commit/e4b5713c7a12fe1e7344ebea92c1d2e0d004aba6))


### Bug Fixes

* **#254:** stop re-posting dismissed and stale chain live activities ([#258](https://github.com/mandrecode/tempo/issues/258)) ([0ad81b9](https://github.com/mandrecode/tempo/commit/0ad81b9f3ae1b15e9364cb463b5ea6a4e58c30c9))

## [1.8.0](https://github.com/mandrecode/tempo/compare/v1.7.0...v1.8.0) (2026-07-24)


### Features

* **#247:** expressive polish — variable font, wavy separators, adaptive layout fixes ([#251](https://github.com/mandrecode/tempo/issues/251)) ([5b5e6bb](https://github.com/mandrecode/tempo/commit/5b5e6bb7c08259c6021aac6fe40516939fde64e1))

## [1.7.0](https://github.com/mandrecode/tempo/compare/v1.6.2...v1.7.0) (2026-07-23)


### Features

* **#245:** two-block layout for Tasks and Routines ([#246](https://github.com/mandrecode/tempo/issues/246)) ([4d9b09a](https://github.com/mandrecode/tempo/commit/4d9b09abf76adb0fcd4b54506733d70c0d3f5ae8))

## [1.6.2](https://github.com/mandrecode/tempo/compare/v1.6.1...v1.6.2) (2026-07-23)


### Bug Fixes

* **#230:** bold linked category names in snackbars instead of quoting ([#241](https://github.com/mandrecode/tempo/issues/241)) ([d23a327](https://github.com/mandrecode/tempo/commit/d23a32706347d53a5b62d0bb4f62d17921a09115))
* **#231:** widget always follows Android dynamic theme ([#240](https://github.com/mandrecode/tempo/issues/240)) ([50b6d18](https://github.com/mandrecode/tempo/commit/50b6d18852ffeca5b6a9f3655a5ed6e4ae89b2b3))
* **#232:** align loading indicator higher on screen ([#237](https://github.com/mandrecode/tempo/issues/237)) ([80fed95](https://github.com/mandrecode/tempo/commit/80fed95371a5c8cfcae9a3c7f1adf5a7eb64063e))
* **#233:** use container-background treatment for priority flag icons ([#239](https://github.com/mandrecode/tempo/issues/239)) ([9406906](https://github.com/mandrecode/tempo/commit/9406906796d43c6d18b97fbc4912815aaf1caddb))
* **#234:** autoscroll category row to selected category on open ([#238](https://github.com/mandrecode/tempo/issues/238)) ([5bb4cb0](https://github.com/mandrecode/tempo/commit/5bb4cb0edf4833b76f22ba5d1cccd2dcecaca645))
* bold linked task/category names in backup validation and conflict messages ([#244](https://github.com/mandrecode/tempo/issues/244)) ([fe78fdf](https://github.com/mandrecode/tempo/commit/fe78fdf16877c7293d120f08ac7d3166ab814713))

## [1.6.1](https://github.com/mandrecode/tempo/compare/v1.6.0...v1.6.1) (2026-07-23)


### Bug Fixes

* **#222:** cut encrypted-DB cold-start latency and hide it behind splash ([#228](https://github.com/mandrecode/tempo/issues/228)) ([0cdab35](https://github.com/mandrecode/tempo/commit/0cdab351bdd76039604bf709224801ec81d218ae))
* **#74:** recover task/habit/chain reminders and live activities after force-close, update, or reboot ([#227](https://github.com/mandrecode/tempo/issues/227)) ([e2b675a](https://github.com/mandrecode/tempo/commit/e2b675a2ccdf92c74939a3983965423d0a528314))

## [1.6.0](https://github.com/mandrecode/tempo/compare/v1.5.0...v1.6.0) (2026-07-22)


### Features

* **#46:** add quick-add-task home-screen widget ([#218](https://github.com/mandrecode/tempo/issues/218)) ([e205a8e](https://github.com/mandrecode/tempo/commit/e205a8ea77b3bad1a2c355dc83e4ce69e5979136))

## [1.5.0](https://github.com/mandrecode/tempo/compare/v1.4.1...v1.5.0) (2026-07-22)


### Features

* **#79:** use Material 3 Expressive loading shapes for first-load state ([#224](https://github.com/mandrecode/tempo/issues/224)) ([b1e5d25](https://github.com/mandrecode/tempo/commit/b1e5d2574f4500b1d2ae5c149ae05554966d2d45))

## [1.4.1](https://github.com/mandrecode/tempo/compare/v1.4.0...v1.4.1) (2026-07-22)


### Bug Fixes

* **#220:** improve what's new generation to avoid manual version linking ([#221](https://github.com/mandrecode/tempo/issues/221)) ([20281c8](https://github.com/mandrecode/tempo/commit/20281c8e057ba8b19300191fae8ec5827a0ca43f))

## [1.4.0](https://github.com/mandrecode/tempo/compare/v1.3.0...v1.4.0) (2026-07-22)


### Features

* **#45:** show chain completion checkbox in habit bottom sheet ([#217](https://github.com/mandrecode/tempo/issues/217)) ([ffde589](https://github.com/mandrecode/tempo/commit/ffde589656556f3273fcbe5b399598f596a23d2f))

## [1.3.0](https://github.com/mandrecode/tempo/compare/v1.2.0...v1.3.0) (2026-07-22)


### Features

* **#28:** encrypt local database and backup exports at rest ([#212](https://github.com/mandrecode/tempo/issues/212)) ([0e8326d](https://github.com/mandrecode/tempo/commit/0e8326df582fcec92128fada3da2ea4e5549f054))

## [1.2.0](https://github.com/mandrecode/tempo/compare/v1.1.0...v1.2.0) (2026-07-21)


### Features

* **#210:** add what's-new onboarding bottom sheet for latest feature ([#211](https://github.com/mandrecode/tempo/issues/211)) ([3e89c56](https://github.com/mandrecode/tempo/commit/3e89c560de9bf84d8dad2c802e69054e7b27752f))

## [1.1.0](https://github.com/mandrecode/tempo/compare/v1.0.0...v1.1.0) (2026-07-21)


### Features

* **#26:** add export/import with schema versioning and conflict reporting ([#208](https://github.com/mandrecode/tempo/issues/208)) ([a709ca0](https://github.com/mandrecode/tempo/commit/a709ca0343e14ffe22de00daa402414d40e04367))


### Bug Fixes

* **#199:** keep settings button visible when floating rail overflows ([#207](https://github.com/mandrecode/tempo/issues/207)) ([11d2b4b](https://github.com/mandrecode/tempo/commit/11d2b4bf0e9b7961291ac6032625b0fe7ddfa755))

## [1.0.0](https://github.com/mandrecode/tempo/compare/v0.9.10...v1.0.0) (2026-07-18)


### Features

* first public release 🎉

## [0.9.10](https://github.com/mandrecode/tempo/compare/v0.9.9...v0.9.10) (2026-07-17)


### Bug Fixes

* **#196:** resolve category colors via app theme, not system theme ([#197](https://github.com/mandrecode/tempo/issues/197)) ([ea4f3b5](https://github.com/mandrecode/tempo/commit/ea4f3b5768feb75accf9427fb335ccec0f75d9d5))

## [0.9.9](https://github.com/mandrecode/tempo/compare/v0.9.8...v0.9.9) (2026-07-17)


### Features

* **#17:** expand icon library with 36 new habit icons ([#171](https://github.com/mandrecode/tempo/issues/171)) ([e0f3dd6](https://github.com/mandrecode/tempo/commit/e0f3dd608ecbfbed933542511d9755bf9e1f18b9))


### Bug Fixes

* **#168:** add checkbox accessibility semantics to task and habit cards (G14) ([#192](https://github.com/mandrecode/tempo/issues/192)) ([e4d3b1a](https://github.com/mandrecode/tempo/commit/e4d3b1a9f3f6f0dc88c14643388e5471576d80f2))
* **#168:** add missing debug previews for pickers, top bar, and task dialogs (G8) ([#187](https://github.com/mandrecode/tempo/issues/187)) ([b2347bd](https://github.com/mandrecode/tempo/commit/b2347bdf415a6ce06ab733f6cf656ff5b8453f25))
* **#168:** document add-action parity between tasks and routines (G13) ([#191](https://github.com/mandrecode/tempo/issues/191)) ([7a190ce](https://github.com/mandrecode/tempo/commit/7a190ce319420c451790f16aff6b0140839cb8bb))
* **#168:** extract shared TempoConfirmDialog component (G7) ([#185](https://github.com/mandrecode/tempo/issues/185)) ([f3ecfd9](https://github.com/mandrecode/tempo/commit/f3ecfd9cd40a5a50d83c57e38d3dbdbd5c00b93d))
* **#168:** extract shared TempoLoadingIndicator component (G11) ([#189](https://github.com/mandrecode/tempo/issues/189)) ([e234d14](https://github.com/mandrecode/tempo/commit/e234d1445169aa62a98425d2d7b307a50cc9acc4))
* **#168:** introduce chainTitle token instead of reusing dialogTitle (G12) ([#190](https://github.com/mandrecode/tempo/issues/190)) ([82e1f3d](https://github.com/mandrecode/tempo/commit/82e1f3dcad086f62fc8366567893c9489aa85485))
* **#168:** remove dead TempoSpacing values and document spacing scope (G6) ([#179](https://github.com/mandrecode/tempo/issues/179)) ([cae5a79](https://github.com/mandrecode/tempo/commit/cae5a79ee855e6dac293d78bee766a69582fa7e0))
* **#168:** standardize completed-state muted text alphas (G15) ([#193](https://github.com/mandrecode/tempo/issues/193)) ([09ccbb0](https://github.com/mandrecode/tempo/commit/09ccbb01e32002eed51573d70a9dd2de8e21f700))
* **#168:** unify checkbox pop scale, document size coupling (G9) ([#188](https://github.com/mandrecode/tempo/issues/188)) ([bd8a132](https://github.com/mandrecode/tempo/commit/bd8a132b0b44d8eaa667a53c4b91974942765322))

## [0.9.8](https://github.com/mandrecode/tempo/compare/v0.9.7...v0.9.8) (2026-07-17)


### Bug Fixes

* **#167:** persist task category revert after moving to another category ([#172](https://github.com/mandrecode/tempo/issues/172)) ([6bdfc63](https://github.com/mandrecode/tempo/commit/6bdfc63c1d9b48fcc7c56d1d8d4f2640f44b4f9a))
* **#168:** add divider under task category chip row (G4) ([#176](https://github.com/mandrecode/tempo/issues/176)) ([a726487](https://github.com/mandrecode/tempo/commit/a726487301bc0c04bd530e87b3b6bd420e676f8b))
* **#168:** align tasks and routines list frame (G3) ([#175](https://github.com/mandrecode/tempo/issues/175)) ([f34eafa](https://github.com/mandrecode/tempo/commit/f34eafad9e3e7ad9eb01fecfd3fe470cf24dae2b))
* **#168:** habit delete dialog no longer says "task" (G1) ([#170](https://github.com/mandrecode/tempo/issues/170)) ([d41bac4](https://github.com/mandrecode/tempo/commit/d41bac4e4f44679fe67e94ed5dcaac319f73d1dd))
* **#168:** make priority colors theme-aware (G2) ([#173](https://github.com/mandrecode/tempo/issues/173)) ([104ef28](https://github.com/mandrecode/tempo/commit/104ef28f582c8988b332b661cafc4dfb7dd34580))
* **#168:** replace ad-hoc font weights with semantic typography tokens (G10) ([#178](https://github.com/mandrecode/tempo/issues/178)) ([0a3496f](https://github.com/mandrecode/tempo/commit/0a3496f8834c2bcf44a6733b2b28af2bb6e47df4))

## [0.9.7](https://github.com/mandrecode/tempo/compare/v0.9.6...v0.9.7) (2026-07-17)


### Bug Fixes

* **#157:** show settings topBar without expanded title at medium/expanded sizes ([#164](https://github.com/mandrecode/tempo/issues/164)) ([5a640d4](https://github.com/mandrecode/tempo/commit/5a640d4da9a7c191e8245fc209f3b05586d6cf03))

## [0.9.6](https://github.com/mandrecode/tempo/compare/v0.9.5...v0.9.6) (2026-07-17)


### Bug Fixes

* **#151:** standardize selected-card style and fix docked pane dismiss flash ([#156](https://github.com/mandrecode/tempo/issues/156)) ([c52250a](https://github.com/mandrecode/tempo/commit/c52250a786bcb4879c13801ebfc39c9bdb2d3702))

## [0.9.5](https://github.com/mandrecode/tempo/compare/v0.9.4...v0.9.5) (2026-07-17)


### Features

* **#17:** rework icon picker with categories and a randomized row ([#155](https://github.com/mandrecode/tempo/issues/155)) ([34400d7](https://github.com/mandrecode/tempo/commit/34400d785f688792302023c0a08fdd33ba85eee3))

## [0.9.4](https://github.com/mandrecode/tempo/compare/v0.9.3...v0.9.4) (2026-07-16)


### Features

* **#142:** adaptive large screen ux ([3e4cdd9](https://github.com/mandrecode/tempo/commit/3e4cdd9e5da7f6e7bc0f702d595794a6fa9c9697)), closes [#142](https://github.com/mandrecode/tempo/issues/142)
* **#151:** add adaptive supporting panes ([#154](https://github.com/mandrecode/tempo/issues/154)) ([84d2697](https://github.com/mandrecode/tempo/commit/84d269708c38d4bfc343cdf9de94fac57bd783eb))
* **#151:** migrate navigation to Navigation 3 ([#153](https://github.com/mandrecode/tempo/issues/153)) ([3e02566](https://github.com/mandrecode/tempo/commit/3e025665aa7260e7161bcf9ab15efae70a0c3b44))

## [0.9.3](https://github.com/mandrecode/tempo/compare/v0.9.2...v0.9.3) (2026-07-16)


### Bug Fixes

* **#17:** improve icon word detection for English and Spanish ([#148](https://github.com/mandrecode/tempo/issues/148)) ([95d0305](https://github.com/mandrecode/tempo/commit/95d030577b9f2ae9143fee48f52793a6d4274343))

## [0.9.2](https://github.com/mandrecode/tempo/compare/v0.9.1...v0.9.2) (2026-07-15)


### Bug Fixes

* **#142:** adapt layouts to window size classes ([#145](https://github.com/mandrecode/tempo/issues/145)) ([c647c17](https://github.com/mandrecode/tempo/commit/c647c17a310e95ea12e64c70699597c46c799e8f))

## [0.9.1](https://github.com/mandrecode/tempo/compare/v0.9.0...v0.9.1) (2026-07-15)


### Bug Fixes

* **#141:** pad snackbars for system nav bar to avoid clashing with floating bar ([#143](https://github.com/mandrecode/tempo/issues/143)) ([64eceba](https://github.com/mandrecode/tempo/commit/64eceba5ec641f0c95c79caf17ee950a67ad64c0))

## [0.9.0](https://github.com/mandrecode/tempo/compare/v0.8.16...v0.9.0) (2026-07-14)


### ⚠ BREAKING CHANGES

* **#20:** add onboarding flow ([#134](https://github.com/mandrecode/tempo/issues/134))

### Features

* **#20:** add onboarding flow ([#134](https://github.com/mandrecode/tempo/issues/134)) ([3f1e31d](https://github.com/mandrecode/tempo/commit/3f1e31d380969b589c37a12fe3ad434a92ae80a2))
* **#39:** add task description auto-dashes ([#137](https://github.com/mandrecode/tempo/issues/137)) ([7144fa7](https://github.com/mandrecode/tempo/commit/7144fa7c0ef89efb80de3eb8b30a8b19fad1d23c))
* **#44:** improve task card style ([#139](https://github.com/mandrecode/tempo/issues/139)) ([26190fa](https://github.com/mandrecode/tempo/commit/26190fa19a6ea3713d2e77a93f04e67a3f970497))
* **#48:** add undoable destructive actions ([#130](https://github.com/mandrecode/tempo/issues/130)) ([ea2a988](https://github.com/mandrecode/tempo/commit/ea2a9886128760ce674f6afe6818645c9eb3e7c2))


### Bug Fixes

* **#75:** soften settings button contrast ([#138](https://github.com/mandrecode/tempo/issues/138)) ([8c43fb9](https://github.com/mandrecode/tempo/commit/8c43fb972866c8157a0812262f43457c07700ebe))

## [0.8.16](https://github.com/mandrecode/tempo/compare/v0.8.15...v0.8.16) (2026-07-14)


### Bug Fixes

* **#120:** suppress reminders for started chains ([#131](https://github.com/mandrecode/tempo/issues/131)) ([770cca4](https://github.com/mandrecode/tempo/commit/770cca46762ffcef1a027765e267fa1b0877de19))
* **#71:** preserve overdue task when unchecking recurrence ([#132](https://github.com/mandrecode/tempo/issues/132)) ([27408bf](https://github.com/mandrecode/tempo/commit/27408bf6995b06d2e96c5dd768a60fc840ea18d4))

## [0.8.15](https://github.com/mandrecode/tempo/compare/v0.8.14...v0.8.15) (2026-07-13)


### Bug Fixes

* **#51:** make main screens edge to edge ([#128](https://github.com/mandrecode/tempo/issues/128)) ([8ebbe74](https://github.com/mandrecode/tempo/commit/8ebbe74ad02488a762f5628b2e599b9426041089))

## [0.8.14](https://github.com/mandrecode/tempo/compare/v0.8.13...v0.8.14) (2026-07-13)


### Features

* **#14:** autoremove completed tasks ([#124](https://github.com/mandrecode/tempo/issues/124)) ([eb32888](https://github.com/mandrecode/tempo/commit/eb32888b0fc39d136ace90a957bb6207e943ff0d))


### Bug Fixes

* **#37:** dismiss keyboard from title fields ([#123](https://github.com/mandrecode/tempo/issues/123)) ([a85ab23](https://github.com/mandrecode/tempo/commit/a85ab23f2d6acdbfab611b14b5b78ac331cee0dc))
* **#49:** align empty habit chain selector ([#126](https://github.com/mandrecode/tempo/issues/126)) ([e1a732b](https://github.com/mandrecode/tempo/commit/e1a732bfd68985b7164a1eab32356dafb4b42279))
* soften neutral card backgrounds ([#127](https://github.com/mandrecode/tempo/issues/127)) ([6aa8987](https://github.com/mandrecode/tempo/commit/6aa8987f1ec8409e55f256c03a4e0d525ca47c31))

## [0.8.13](https://github.com/mandrecode/tempo/compare/v0.8.12...v0.8.13) (2026-07-13)


### Features

* **#50:** restyle background and card colors ([#121](https://github.com/mandrecode/tempo/issues/121)) ([2f78f77](https://github.com/mandrecode/tempo/commit/2f78f7732a6988f46b860268b24690af5fdc7044))

## [0.8.12](https://github.com/mandrecode/tempo/compare/v0.8.11...v0.8.12) (2026-07-02)


### Features

* **#47:** redesign Settings from Didi reference ([#112](https://github.com/mandrecode/tempo/issues/112)) ([4257053](https://github.com/mandrecode/tempo/commit/4257053477e97111b3114d4948a6789120758d2a))

## [0.8.11](https://github.com/mandrecode/tempo/compare/v0.8.10...v0.8.11) (2026-07-01)


### Features

* **#75:** add animated settings button ([#111](https://github.com/mandrecode/tempo/issues/111)) ([b9d5539](https://github.com/mandrecode/tempo/commit/b9d5539a26a1daa8737b77c418eda3e9aecedee3))

## [0.8.10](https://github.com/mandrecode/tempo/compare/v0.8.9...v0.8.10) (2026-06-30)


### Features

* **#90:** add list bottom scroll clearance ([#109](https://github.com/mandrecode/tempo/issues/109)) ([2d0c5c3](https://github.com/mandrecode/tempo/commit/2d0c5c36315308c85c62ebcd8b881ca69c4209d0))


### Bug Fixes

* **#89:** restore predictive back for bottom sheets ([#105](https://github.com/mandrecode/tempo/issues/105)) ([9b86eeb](https://github.com/mandrecode/tempo/commit/9b86eebab3b484b2bab6046477548171daef99ce))

## [0.8.9](https://github.com/mandrecode/tempo/compare/v0.8.8...v0.8.9) (2026-06-30)


### Bug Fixes

* **#72:** suppress delayed completed reminders ([#103](https://github.com/mandrecode/tempo/issues/103)) ([f3fc252](https://github.com/mandrecode/tempo/commit/f3fc25273e2b0d065d853973879d0617151c14f6))
* **#91:** restore live notification chain date ([#102](https://github.com/mandrecode/tempo/issues/102)) ([4955be0](https://github.com/mandrecode/tempo/commit/4955be007bd79c413f6e58bf55b3a31683641d8d))

## [0.8.8](https://github.com/mandrecode/tempo/compare/v0.8.7...v0.8.8) (2026-06-29)


### Bug Fixes

* **#95:** restore habit reminder scheduling ([#99](https://github.com/mandrecode/tempo/issues/99)) ([b6cb8a4](https://github.com/mandrecode/tempo/commit/b6cb8a4f385896d1502f478b52119d91687d0fd8))

## [0.8.7](https://github.com/mandrecode/tempo/compare/v0.8.6...v0.8.7) (2026-06-29)


### Bug Fixes

* **#36:** recognize description links ([#98](https://github.com/mandrecode/tempo/issues/98)) ([adf1d3a](https://github.com/mandrecode/tempo/commit/adf1d3a8b9e8d11703452074479f0c72784c13d2))

## [0.8.6](https://github.com/mandrecode/tempo/compare/v0.8.5...v0.8.6) (2026-06-24)


### Bug Fixes

* **#73:** skip completed habit reminders ([2856c80](https://github.com/mandrecode/tempo/commit/2856c80832c1fd03f88e74f72541fde1c0df57d7)), closes [#73](https://github.com/mandrecode/tempo/issues/73)

## [0.8.5](https://github.com/mandrecode/tempo-public-staging/compare/v0.8.4...v0.8.5) (2026-06-21)


### Bug Fixes

* **#773:** disable completed task priority edits ([e754d3d](https://github.com/mandrecode/tempo-public-staging/commit/e754d3dc2dc979314b12a25e7a4d56cde4c37aaa))

## Changelog

This public repository starts with a clean git history.

Earlier private development history is intentionally not mirrored here to avoid
publishing historical author metadata. Future releases will be generated from
this public baseline by release-please.
