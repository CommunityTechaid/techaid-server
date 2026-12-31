# Changelog

## [6.6.0](https://github.com/CommunityTechaid/techaid-server/compare/v6.5.0...v6.6.0) (2026-12-22)


### Features

* per-IP request budgets for the referee lookup and delivery availability ([#467](https://github.com/CommunityTechaid/techaid-server/issues/467)) ([5f7e8ef](https://github.com/CommunityTechaid/techaid-server/commit/5f7e8ef19553dcdacb6922d72fbe7fe191f67342))
* **security:** log anonymous GraphQL calls that bypass the public gateway ([#455](https://github.com/CommunityTechaid/techaid-server/issues/455)) ([2763d3d](https://github.com/CommunityTechaid/techaid-server/commit/2763d3d9244b6603e070c25454d4524be2386931))
* **security:** optional Cloudflare Access token check (off by default) ([#459](https://github.com/CommunityTechaid/techaid-server/issues/459)) ([d245540](https://github.com/CommunityTechaid/techaid-server/commit/d2455401f6a9b2244a909da11906d579c829af1a))
* **security:** return buildInfo only to signed-in callers ([#456](https://github.com/CommunityTechaid/techaid-server/issues/456)) ([d388d60](https://github.com/CommunityTechaid/techaid-server/commit/d388d602056d8e0752628db3b720eeb20f28cc2a))
* **security:** trust the public gateway's client IP when its secret matches ([#451](https://github.com/CommunityTechaid/techaid-server/issues/451)) ([900d126](https://github.com/CommunityTechaid/techaid-server/commit/900d12616ea13f4fd6f91c370330a54a3bba8339))
* **security:** trust the public gateway's Turnstile check on bookings ([#454](https://github.com/CommunityTechaid/techaid-server/issues/454)) ([3db97ff](https://github.com/CommunityTechaid/techaid-server/commit/3db97ff8e77ffbf77141d476823cb14cb5c23053))
* seed the public-pages-moved feature flag (off) ([#458](https://github.com/CommunityTechaid/techaid-server/issues/458)) ([9a42d14](https://github.com/CommunityTechaid/techaid-server/commit/9a42d14141988c510f01438150754892cc28b5b8))


### Bug Fixes

* **mail:** don't send email to reserved test domains ([#453](https://github.com/CommunityTechaid/techaid-server/issues/453)) ([7bddc1d](https://github.com/CommunityTechaid/techaid-server/commit/7bddc1da48e3c9d5760f9dee97503928f609d758))

## [6.5.0](https://github.com/CommunityTechaid/techaid-server/compare/v6.4.0...v6.5.0) (2026-12-17)


### Features

* **security:** optional check that requests arrived via the CDN edge ([#447](https://github.com/CommunityTechaid/techaid-server/issues/447)) ([6e616a0](https://github.com/CommunityTechaid/techaid-server/commit/6e616a014d753c4281bd8d9c8460b48649d81b3a))


### Bug Fixes

* **auth:** task-alert digest settings are readable by staff only ([#443](https://github.com/CommunityTechaid/techaid-server/issues/443)) ([8495afd](https://github.com/CommunityTechaid/techaid-server/commit/8495afd742fa83b424f25a34be87795d6124a9e8))
* **gdpr:** donor audit-trail scrub also catches already-erased donors ([#441](https://github.com/CommunityTechaid/techaid-server/issues/441)) ([16ed9e6](https://github.com/CommunityTechaid/techaid-server/commit/16ed9e630e7e0d3638b04968a312106b3733c877))
* **gdpr:** retention rule for delivery booking override notes ([#446](https://github.com/CommunityTechaid/techaid-server/issues/446)) ([006b006](https://github.com/CommunityTechaid/techaid-server/commit/006b006ba20a4bc5540e856568dd52142d71aebc))
* **gdpr:** retention rule for delivery bookings ([#444](https://github.com/CommunityTechaid/techaid-server/issues/444)) ([d2753e5](https://github.com/CommunityTechaid/techaid-server/commit/d2753e57acbf3b919d5e6dce5094bdca93b24904))

## [6.4.0](https://github.com/CommunityTechaid/techaid-server/compare/v6.3.0...v6.4.0) (2026-12-16)


### Features

* **audit:** donor audit history ([#266](https://github.com/CommunityTechaid/techaid-server/issues/266)) ([af22936](https://github.com/CommunityTechaid/techaid-server/commit/af229363b46ea928cfce537180ec98f16357e72a))
* **audit:** referee and donor audit history ([#266](https://github.com/CommunityTechaid/techaid-server/issues/266)) ([1c02fdc](https://github.com/CommunityTechaid/techaid-server/commit/1c02fdcb546f3ba4e10b43173d44d9fa2ba8cf1f))
* **audit:** referee audit history ([#266](https://github.com/CommunityTechaid/techaid-server/issues/266)) ([14c5f5b](https://github.com/CommunityTechaid/techaid-server/commit/14c5f5b0a4e3a120e30ccf8d8f698fad26f32a5d))


### Bug Fixes

* access log reports the real response size ([#430](https://github.com/CommunityTechaid/techaid-server/issues/430)) ([#431](https://github.com/CommunityTechaid/techaid-server/issues/431)) ([a11a0fe](https://github.com/CommunityTechaid/techaid-server/commit/a11a0fe4086a7054ef64ce807fa83a2c15a84735))
* **deps:** embedded Tomcat 11.0.30 ([#436](https://github.com/CommunityTechaid/techaid-server/issues/436)) ([a33a645](https://github.com/CommunityTechaid/techaid-server/commit/a33a64599f7acbd31a8a8dd2fce7386e2091dca3))
* **hooks:** package-age-guard ignores heredocs, quoted text and prose ([#437](https://github.com/CommunityTechaid/techaid-server/issues/437)) ([698e505](https://github.com/CommunityTechaid/techaid-server/commit/698e505c2b9f65ee06ed17449b6cbbde08345a41))

## [6.3.0](https://github.com/CommunityTechaid/techaid-server/compare/v6.2.1...v6.3.0) (2026-12-04)


### Features

* **audit:** referee, donor and donor-parent audit history ([#266](https://github.com/CommunityTechaid/techaid-server/issues/266)) ([#416](https://github.com/CommunityTechaid/techaid-server/issues/416)) ([b977a6c](https://github.com/CommunityTechaid/techaid-server/commit/b977a6c884c4e9f40ed0d492ae695f2a7a680315))
* fewer-devices task alert and counts-only weekly email ([#403](https://github.com/CommunityTechaid/techaid-server/issues/403)) ([59bf3ef](https://github.com/CommunityTechaid/techaid-server/commit/59bf3efd1fa2e6a8b9ca941aa593a4c55184ee0d)), closes [#331](https://github.com/CommunityTechaid/techaid-server/issues/331)
* stock-based availability (Auto from stock) behind a feature flag ([#412](https://github.com/CommunityTechaid/techaid-server/issues/412)) ([a720f7d](https://github.com/CommunityTechaid/techaid-server/commit/a720f7de02f8a976a449a1c585d7a63b70c171c5))
* task alerts — request statusUpdatedAt, taskAlerts query, weekly digest ([#397](https://github.com/CommunityTechaid/techaid-server/issues/397)) ([42f1172](https://github.com/CommunityTechaid/techaid-server/commit/42f1172b28c2afb879358d485ca9d466ab7aaa5b))


### Bug Fixes

* **deps:** kotlin-reflect back on the compiler version (2.4.21) ([#404](https://github.com/CommunityTechaid/techaid-server/issues/404)) ([0703a08](https://github.com/CommunityTechaid/techaid-server/commit/0703a08e2624daf1859d4453f376c510633fea09))
* **deps:** Spring Boot 4.2.0 and Tomcat 11.0.29 ([#402](https://github.com/CommunityTechaid/techaid-server/issues/402)) ([fdd3df8](https://github.com/CommunityTechaid/techaid-server/commit/fdd3df838c55184382708480362dc00d38af1fd4))
* **security:** kit and device-request audit history require admin authorities ([#419](https://github.com/CommunityTechaid/techaid-server/issues/419)) ([3e9d680](https://github.com/CommunityTechaid/techaid-server/commit/3e9d68043225d72a76de2c6e24f05366ed62d0d7))
* **security:** public-surface hardening from the December attack-surface review ([#400](https://github.com/CommunityTechaid/techaid-server/issues/400)) ([08f576d](https://github.com/CommunityTechaid/techaid-server/commit/08f576d646f0da0095bb0cba689ea1a77b8d6bcf))
* **security:** tighten three public mutations ([#407](https://github.com/CommunityTechaid/techaid-server/issues/407)) ([2d2bafe](https://github.com/CommunityTechaid/techaid-server/commit/2d2bafeb1ec11360db71c0b107cd05c5e3f37a40))


### Reverts

* take out the referee and donor audit queries ([#416](https://github.com/CommunityTechaid/techaid-server/issues/416)) ([#417](https://github.com/CommunityTechaid/techaid-server/issues/417)) ([f3cc94c](https://github.com/CommunityTechaid/techaid-server/commit/f3cc94ce838fe0bd4328be482a05552c22c37d6d))

## [6.2.1](https://github.com/CommunityTechaid/techaid-server/compare/v6.2.0...v6.2.1) (2026-11-16)


### Bug Fixes

* **auth:** request and referee guards no longer accept *:organisations ([#348](https://github.com/CommunityTechaid/techaid-server/issues/348)) ([#388](https://github.com/CommunityTechaid/techaid-server/issues/388)) ([2d2c5fd](https://github.com/CommunityTechaid/techaid-server/commit/2d2c5fd5e036de3e519ecd09f302df977a964952))

## [6.2.0](https://github.com/CommunityTechaid/techaid-server/compare/v6.1.0...v6.2.0) (2026-11-16)


### Features

* submitEqualities, the native equalities form's submit (Sheet only) ([#383](https://github.com/CommunityTechaid/techaid-server/issues/383)) ([4121115](https://github.com/CommunityTechaid/techaid-server/commit/412111531432b016c18424a4d7f5bfc0a7ce97c7))


### Bug Fixes

* **security:** turn off the unused form login on /login, behind a fallback switch ([#386](https://github.com/CommunityTechaid/techaid-server/issues/386)) ([14112f6](https://github.com/CommunityTechaid/techaid-server/commit/14112f6dfdd4248827b6bd119774af50b7621aba))

## [6.1.0](https://github.com/CommunityTechaid/techaid-server/compare/v6.0.1...v6.1.0) (2026-11-16)


### Features

* log a client-supplied error ref with GraphQL errors and return it in extensions ([#371](https://github.com/CommunityTechaid/techaid-server/issues/371)) ([#376](https://github.com/CommunityTechaid/techaid-server/issues/376)) ([206329c](https://github.com/CommunityTechaid/techaid-server/commit/206329cac774367b9e3fe86324fa68664ecb9c89))
* **membership:** near/at-limit organisation filter and organisation audit history ([#363](https://github.com/CommunityTechaid/techaid-server/issues/363)) ([cc14ed4](https://github.com/CommunityTechaid/techaid-server/commit/cc14ed49d2ee566454ae01cd88a036fa983f7d67)), closes [#266](https://github.com/CommunityTechaid/techaid-server/issues/266)


### Bug Fixes

* enforce the public device offer in createDeviceRequest ([#367](https://github.com/CommunityTechaid/techaid-server/issues/367)) ([#369](https://github.com/CommunityTechaid/techaid-server/issues/369)) ([bf278a0](https://github.com/CommunityTechaid/techaid-server/commit/bf278a0f03d44bad14cfea94e621b84504ffe139))
* GDPR-erased referee contacts can only be archived, not edited ([#372](https://github.com/CommunityTechaid/techaid-server/issues/372)) ([6ee07d2](https://github.com/CommunityTechaid/techaid-server/commit/6ee07d240d3727649d696ec413cf75d432a350b9))
* **gdpr:** cleanup deletes the notes of erased referee contacts ([#375](https://github.com/CommunityTechaid/techaid-server/issues/375)) ([07cc46e](https://github.com/CommunityTechaid/techaid-server/commit/07cc46ea6724e44cd29f1611bb1774635254f0c6)), closes [#374](https://github.com/CommunityTechaid/techaid-server/issues/374)
* **kits:** createKit no longer accepts the legacy attributes block (removes the [#350](https://github.com/CommunityTechaid/techaid-server/issues/350) shim) ([#373](https://github.com/CommunityTechaid/techaid-server/issues/373)) ([1fa977c](https://github.com/CommunityTechaid/techaid-server/commit/1fa977c8c2b2b0a59143c4ae42630a3ae5c25dfb))

## [6.0.1](https://github.com/CommunityTechaid/techaid-server/compare/v6.0.0...v6.0.1) (2026-11-10)


### Bug Fixes

* **delivery:** re-saving a delivery day's boroughs no longer violates the unique constraint ([#360](https://github.com/CommunityTechaid/techaid-server/issues/360)) ([#361](https://github.com/CommunityTechaid/techaid-server/issues/361)) ([b45659b](https://github.com/CommunityTechaid/techaid-server/commit/b45659b954a7321a43ee9d847f5e595a8166c1f7))
* record delivery configuration changes in settings history ([#359](https://github.com/CommunityTechaid/techaid-server/issues/359)) ([864184f](https://github.com/CommunityTechaid/techaid-server/commit/864184f23a68b7bbc2090de8dc5cf04af19db2de))

## [6.0.0](https://github.com/CommunityTechaid/techaid-server/compare/v5.1.0...v6.0.0) (2026-11-09)


### ⚠ BREAKING CHANGES

* **kits:** Kit.attributes and the attributes inputs/filter are gone. The dashboard's kit-info query and kit-index search select/send them, so the matching dashboard change must be deployed first (it is safe against the old server).

### Features

* **auth:** accept write:requests / write:referees alongside write:organisations ([#265](https://github.com/CommunityTechaid/techaid-server/issues/265)) ([#337](https://github.com/CommunityTechaid/techaid-server/issues/337)) ([1f0d835](https://github.com/CommunityTechaid/techaid-server/commit/1f0d83503cefe674edb49c604667bca813593dab))
* **auth:** keep UAT and production tokens apart; dev:tech wildcard for local/UAT ([#330](https://github.com/CommunityTechaid/techaid-server/issues/330)) ([14b7a04](https://github.com/CommunityTechaid/techaid-server/commit/14b7a048e2c3c23c2f3646b963f5235e38cb470f))
* **auth:** nested field guards accept split read permissions ([#341](https://github.com/CommunityTechaid/techaid-server/issues/341)) ([#342](https://github.com/CommunityTechaid/techaid-server/issues/342)) ([c8fc0b6](https://github.com/CommunityTechaid/techaid-server/commit/c8fc0b65bee2e1237415111d7de03a062385c356))
* **auth:** split read/delete organisations permissions — phase 1 ([#338](https://github.com/CommunityTechaid/techaid-server/issues/338)) ([#340](https://github.com/CommunityTechaid/techaid-server/issues/340)) ([857e952](https://github.com/CommunityTechaid/techaid-server/commit/857e9528c5576bfd977b05cd75c2686898576d6d))
* change history for admin-panel settings ([#327](https://github.com/CommunityTechaid/techaid-server/issues/327)) ([#328](https://github.com/CommunityTechaid/techaid-server/issues/328)) ([600e925](https://github.com/CommunityTechaid/techaid-server/commit/600e92576767a204b7e5fb13bef2374895dce244))
* **delivery:** admin exception bookings that bypass capacity ([#73](https://github.com/CommunityTechaid/techaid-server/issues/73)) ([#347](https://github.com/CommunityTechaid/techaid-server/issues/347)) ([dab64dd](https://github.com/CommunityTechaid/techaid-server/commit/dab64dd8558b1fd694e0a3d1f34f2214bb2645f8))
* **kits:** battery-health guard on allocation statuses, shadow mode ([#264](https://github.com/CommunityTechaid/techaid-server/issues/264)) ([#344](https://github.com/CommunityTechaid/techaid-server/issues/344)) ([868c9d0](https://github.com/CommunityTechaid/techaid-server/commit/868c9d05fe1725ba31a6c1c293e18341fe6c739d))
* **kits:** retire kit attributes from the GraphQL API ([#151](https://github.com/CommunityTechaid/techaid-server/issues/151), [#222](https://github.com/CommunityTechaid/techaid-server/issues/222)) ([#346](https://github.com/CommunityTechaid/techaid-server/issues/346)) ([64884e2](https://github.com/CommunityTechaid/techaid-server/commit/64884e2b81cbcd1fd17e3caea81891aa924dad71))
* **permissions:** read:requests for delivery bookings and a narrow membership hint query ([#345](https://github.com/CommunityTechaid/techaid-server/issues/345)) ([#351](https://github.com/CommunityTechaid/techaid-server/issues/351)) ([046d2a5](https://github.com/CommunityTechaid/techaid-server/commit/046d2a59c18ddd17e9f05d8e495ca73f56932e8a))
* public request-limit status for the request form ([#336](https://github.com/CommunityTechaid/techaid-server/issues/336)) ([#339](https://github.com/CommunityTechaid/techaid-server/issues/339)) ([4b6c07c](https://github.com/CommunityTechaid/techaid-server/commit/4b6c07cff1ad269433da789eedfa174f0988ec3e))


### Bug Fixes

* **delivery:** a rejected public booking returns exactly one error ([#230](https://github.com/CommunityTechaid/techaid-server/issues/230)) ([#343](https://github.com/CommunityTechaid/techaid-server/issues/343)) ([4e52f0b](https://github.com/CommunityTechaid/techaid-server/commit/4e52f0b988346ecefe05cb42d4ad446e85446409))
* **deps:** raise opentelemetry-api to 1.67.0 ([#353](https://github.com/CommunityTechaid/techaid-server/issues/353)) ([fecbcc8](https://github.com/CommunityTechaid/techaid-server/commit/fecbcc8396f7a1d8fe04feeef34142fa81aee8ad))
* **filters:** group OR alternatives in the five remaining where-inputs ([#169](https://github.com/CommunityTechaid/techaid-server/issues/169)) ([#349](https://github.com/CommunityTechaid/techaid-server/issues/349)) ([a25d532](https://github.com/CommunityTechaid/techaid-server/commit/a25d53238c5ce5eab5d0a1c3768f1d971a28a178))
* **kits:** createKit accepts the legacy attributes block again, deprecated and ignored ([#350](https://github.com/CommunityTechaid/techaid-server/issues/350)) ([246c1cd](https://github.com/CommunityTechaid/techaid-server/commit/246c1cdc04862b440ad64a55569dc19b6ec56da4))
* **security:** limit the anonymous organisation lookup ([#352](https://github.com/CommunityTechaid/techaid-server/issues/352)) ([#354](https://github.com/CommunityTechaid/techaid-server/issues/354)) ([f9f2ea8](https://github.com/CommunityTechaid/techaid-server/commit/f9f2ea8b9bf86f9dfec03a0d13f9f5cc662bb3e2))

## [5.1.0](https://github.com/CommunityTechaid/techaid-server/compare/v5.0.3...v5.1.0) (2026-11-02)


### Features

* **dev:** full synthetic seed for local databases and UAT ([#326](https://github.com/CommunityTechaid/techaid-server/issues/326)) ([c2238ce](https://github.com/CommunityTechaid/techaid-server/commit/c2238ced88310f670ee89a45fe326cdef267bdea))
* membership end date; lapsed and free tiers use the 1 February default year ([#315](https://github.com/CommunityTechaid/techaid-server/issues/315)) ([b68079f](https://github.com/CommunityTechaid/techaid-server/commit/b68079fbe49164faa433248f6a58a74b12ecbdc4)), closes [#311](https://github.com/CommunityTechaid/techaid-server/issues/311)
* membership tiers, yearly request allowance and API ([#311](https://github.com/CommunityTechaid/techaid-server/issues/311)) ([c2c807f](https://github.com/CommunityTechaid/techaid-server/commit/c2c807fe4cfb8d5fd014c16ba8a591127c052f2c))


### Bug Fixes

* **db:** give kits.archived the 'N' default ([#319](https://github.com/CommunityTechaid/techaid-server/issues/319)) ([02131e9](https://github.com/CommunityTechaid/techaid-server/commit/02131e970a12043db812536af152174ac1d9a787))

## [5.0.3](https://github.com/CommunityTechaid/techaid-server/compare/v5.0.2...v5.0.3) (2026-10-27)


### Bug Fixes

* **docker:** apply Alpine package updates in the runtime image ([#306](https://github.com/CommunityTechaid/techaid-server/issues/306)) ([543047e](https://github.com/CommunityTechaid/techaid-server/commit/543047e06b44bb0765df8083c8a00cfd01457981))
* **docker:** drop unused curl and bash from the runtime image ([#298](https://github.com/CommunityTechaid/techaid-server/issues/298)) ([bf73c49](https://github.com/CommunityTechaid/techaid-server/commit/bf73c49732cc90aa8d70cde305ef35675d61282e))
* **docker:** drop wget from the runtime image and verify the agent jar ([#294](https://github.com/CommunityTechaid/techaid-server/issues/294)) ([bb1b12d](https://github.com/CommunityTechaid/techaid-server/commit/bb1b12d6c2089099ec84d6c8942a84b729b8b506))
* **security:** cap GraphQL query cost before execution ([#297](https://github.com/CommunityTechaid/techaid-server/issues/297)) ([f19e30b](https://github.com/CommunityTechaid/techaid-server/commit/f19e30b19b0e44428e202791b82950cee33582d0))
* **security:** require staff authority to create referee contacts ([#303](https://github.com/CommunityTechaid/techaid-server/issues/303)) ([5093b9a](https://github.com/CommunityTechaid/techaid-server/commit/5093b9a326a771d3d33f3984f63ed11bc164f91c))
* **security:** restrict sort fields on public list queries ([#299](https://github.com/CommunityTechaid/techaid-server/issues/299)) ([96c7238](https://github.com/CommunityTechaid/techaid-server/commit/96c723837f807e0725aaf4e131256a2b70e95ec9))
* **security:** serve only published posts to callers without read:content ([#301](https://github.com/CommunityTechaid/techaid-server/issues/301)) ([21ffb49](https://github.com/CommunityTechaid/techaid-server/commit/21ffb49ed8f0f1c6f047f4a400e8e57f78df331c))
* **security:** throttle the public referral-form creates per client IP ([#300](https://github.com/CommunityTechaid/techaid-server/issues/300)) ([1f5d622](https://github.com/CommunityTechaid/techaid-server/commit/1f5d622e28df89e70f9ca981e7cd74bea0f96dde))
* **security:** trust CF-Connecting-IP only from Cloudflare peers and bound the limiter map ([#295](https://github.com/CommunityTechaid/techaid-server/issues/295)) ([829f581](https://github.com/CommunityTechaid/techaid-server/commit/829f58199f6a523c0cf0e0cfffec794eebca8b32))

## [5.0.2](https://github.com/CommunityTechaid/techaid-server/compare/v5.0.1...v5.0.2) (2026-10-24)


### Bug Fixes

* **deps:** bump Spring Boot to 4.1.2 for Tomcat and Jackson CVEs ([#288](https://github.com/CommunityTechaid/techaid-server/issues/288)) ([caccafe](https://github.com/CommunityTechaid/techaid-server/commit/caccafe1fbf9e3fe43c19a5aab6b1b7a025499cd))
* **security:** narrow the return types of the public create mutations ([#290](https://github.com/CommunityTechaid/techaid-server/issues/290)) ([b370a75](https://github.com/CommunityTechaid/techaid-server/commit/b370a756dcca79cc44aa834fb3c13797d861231d))

## [5.0.1](https://github.com/CommunityTechaid/techaid-server/compare/v5.0.0...v5.0.1) (2026-10-07)


### Bug Fixes

* **docker:** build Dockerfile.dev with the repo's Gradle wrapper ([#243](https://github.com/CommunityTechaid/techaid-server/issues/243)) ([4949e44](https://github.com/CommunityTechaid/techaid-server/commit/4949e44fcc378c0ad713afe51b484223d42a967a))

## [5.0.0](https://github.com/CommunityTechaid/techaid-server/compare/v4.0.0...v5.0.0) (2026-10-07)


### ⚠ BREAKING CHANGES

* the location(address:) query and the Coordinates type are removed from the GraphQL schema.

### Features

* remove unused location geocoding query ([#238](https://github.com/CommunityTechaid/techaid-server/issues/238)) ([9c37570](https://github.com/CommunityTechaid/techaid-server/commit/9c3757071bc5cc58363eb9248f594aa218b51dfe)), closes [#186](https://github.com/CommunityTechaid/techaid-server/issues/186)

## [4.0.0](https://github.com/CommunityTechaid/techaid-server/compare/v3.3.0...v4.0.0) (2026-10-07)


### ⚠ BREAKING CHANGES

* Spring Boot 4.1.1 dependency currency ([#209](https://github.com/CommunityTechaid/techaid-server/issues/209)) (#223)

### Features

* **ci:** fast-forward master to the deployed commit after a prod promote ([#204](https://github.com/CommunityTechaid/techaid-server/issues/204)) ([4d1696b](https://github.com/CommunityTechaid/techaid-server/commit/4d1696bb4f2060bd192b0f86f477a733cbdd3206))
* Spring Boot 4.1.1 dependency currency ([#209](https://github.com/CommunityTechaid/techaid-server/issues/209)) ([#223](https://github.com/CommunityTechaid/techaid-server/issues/223)) ([e024b7e](https://github.com/CommunityTechaid/techaid-server/commit/e024b7e5f7fc2289cb0a2d408c780723abc01fad))


### Bug Fixes

* **security:** close three unauthenticated surfaces ([#210](https://github.com/CommunityTechaid/techaid-server/issues/210)) ([eab3321](https://github.com/CommunityTechaid/techaid-server/commit/eab3321c050134a785c35f25bb24acc1ca36a204))
* **security:** require an exact email on the anonymous referee lookup ([#206](https://github.com/CommunityTechaid/techaid-server/issues/206)) ([ac719a0](https://github.com/CommunityTechaid/techaid-server/commit/ac719a0b59cfe44f3c4cadee5764f5d97bbd1722))
* **security:** stop echoing raw exception text to anonymous callers ([#207](https://github.com/CommunityTechaid/techaid-server/issues/207)) ([f4f05c8](https://github.com/CommunityTechaid/techaid-server/commit/f4f05c834aa9beed76acad49b25b5ae91b1f240d))

## [3.3.0](https://github.com/CommunityTechaid/techaid-server/compare/v3.2.0...v3.3.0) (2026-09-10)


### Features

* **kits:** let updateKits carry a note for every kit in the batch ([#201](https://github.com/CommunityTechaid/techaid-server/issues/201)) ([1d05603](https://github.com/CommunityTechaid/techaid-server/commit/1d05603c7d0925cebc83f65dce56fa24239310d9))


### Bug Fixes

* **security:** close GraphQL introspection to anonymous callers ([#199](https://github.com/CommunityTechaid/techaid-server/issues/199)) ([4def978](https://github.com/CommunityTechaid/techaid-server/commit/4def9786fdb2db8683a07fa034aacabb9045a616))

## [3.2.0](https://github.com/CommunityTechaid/techaid-server/compare/v3.1.0...v3.2.0) (2026-09-08)


### ⚠ BREAKING CHANGES

* **delivery:** the allowAdditionalDeliveryBooking mutation and the additionalBookingAllowed field on DeliveryBookingAdmin are removed. The delivery_booking_overrides table is deliberately left in place, unused, rather than dropped, so the record of who granted what survives.

### Features

* **delivery:** status-gated booking, borough delivery days, stale-slot hiding ([#193](https://github.com/CommunityTechaid/techaid-server/issues/193)) ([ce1a0a7](https://github.com/CommunityTechaid/techaid-server/commit/ce1a0a7a412825c63bf92506a64a18dc659f3454))


### Bug Fixes

* **delivery:** let older dashboard builds save delivery settings ([#196](https://github.com/CommunityTechaid/techaid-server/issues/196)) ([08d7fd1](https://github.com/CommunityTechaid/techaid-server/commit/08d7fd1c5dd47d4a18466f8094e434a88dea346c))


### Miscellaneous Chores

* release the delivery changes as 3.2.0, not 4.0.0 ([#195](https://github.com/CommunityTechaid/techaid-server/issues/195)) ([e10b7f7](https://github.com/CommunityTechaid/techaid-server/commit/e10b7f7662e11c1c5c033a41456a561970e3ab65))

## [3.1.0](https://github.com/CommunityTechaid/techaid-server/compare/v3.0.1...v3.1.0) (2026-08-22)


### Features

* **delivery:** the UAT feedback round — phone, email, duplicate rule, delete unwind, borough gate ([#188](https://github.com/CommunityTechaid/techaid-server/issues/188)) ([7d4f8cb](https://github.com/CommunityTechaid/techaid-server/commit/7d4f8cbf18daceb54ee5832cf40039a1f9ae9637))


### Bug Fixes

* **delivery:** match the duplicate-booking copy to the any-booking rule ([#190](https://github.com/CommunityTechaid/techaid-server/issues/190)) ([55bead7](https://github.com/CommunityTechaid/techaid-server/commit/55bead79467458ebfc041cfcf1b93150180610f8))

## [3.0.1](https://github.com/CommunityTechaid/techaid-server/compare/v3.0.0...v3.0.1) (2026-08-19)


### Bug Fixes

* **kits:** finish the updated_at repair using status history ([#183](https://github.com/CommunityTechaid/techaid-server/issues/183)) ([9396df5](https://github.com/CommunityTechaid/techaid-server/commit/9396df537e970a75123c729df7ba6660d7b4c164))

## [3.0.0](https://github.com/CommunityTechaid/techaid-server/compare/v2.7.0...v3.0.0) (2026-08-18)


### ⚠ BREAKING CHANGES

* **gdpr:** drop the coordinates columns from donors and kits ([#180](https://github.com/CommunityTechaid/techaid-server/issues/180))
* **gdpr:** Donor.coordinates and Kit.coordinates are removed from the GraphQL schema. Audited against techaid-dashboard: zero references to coordinates, Coordinates or location(address anywhere under src/. The bulk insert script and the TechAid database updater service used by Theta were checked too.
* **gdpr:** the `gdpr-in-app-cleanup` feature flag is removed. Images built before this change read that flag and fail closed when the row is absent, so rolling production back past this migration stops retention silently - V26.08.18.1500 carries the one-line restore. The dashboard's hard-coded metadata entry for the key is now dead and should be removed on its own schedule; it decorates API rows rather than driving them, so the flags page is unaffected.

### Features

* **gdpr:** drop the coordinates columns from donors and kits ([#180](https://github.com/CommunityTechaid/techaid-server/issues/180)) ([bc25ccc](https://github.com/CommunityTechaid/techaid-server/commit/bc25ccc8fe15a983256bb3ec3a84241c58f68c6f)), closes [#161](https://github.com/CommunityTechaid/techaid-server/issues/161)
* **gdpr:** make the in-app retention job the only retention path ([#175](https://github.com/CommunityTechaid/techaid-server/issues/175)) ([3bc9e9b](https://github.com/CommunityTechaid/techaid-server/commit/3bc9e9bc3f6d7bf6334a5a05bb8f0d81f9b78920)), closes [#62](https://github.com/CommunityTechaid/techaid-server/issues/62)
* **gdpr:** stop persisting coordinates on donors and kits ([#179](https://github.com/CommunityTechaid/techaid-server/issues/179)) ([11f30a0](https://github.com/CommunityTechaid/techaid-server/commit/11f30a0a4b1f05d38173f019352f61f6fd1902bd)), closes [#161](https://github.com/CommunityTechaid/techaid-server/issues/161)
* **kits:** tell the device history which revisions changed nothing ([#178](https://github.com/CommunityTechaid/techaid-server/issues/178)) ([9bea406](https://github.com/CommunityTechaid/techaid-server/commit/9bea40696bd481898f0395079f029d868fe3adef)), closes [#148](https://github.com/CommunityTechaid/techaid-server/issues/148)


### Bug Fixes

* **gdpr:** track the shipped referee activity scope in the verification script ([#173](https://github.com/CommunityTechaid/techaid-server/issues/173)) ([0252c9c](https://github.com/CommunityTechaid/techaid-server/commit/0252c9cf21c9969ea544f84aeb8b66763232be26))
* **kits:** correct updated_at polluted by [#148](https://github.com/CommunityTechaid/techaid-server/issues/148), and stop deleteDonor throwing ([#177](https://github.com/CommunityTechaid/techaid-server/issues/177)) ([134e0ec](https://github.com/CommunityTechaid/techaid-server/commit/134e0ec51cbebd7a1e36888ec1d24c1d01ec85f0))

## [2.7.0](https://github.com/CommunityTechaid/techaid-server/compare/v2.6.0...v2.7.0) (2026-08-17)


### Features

* **availability:** borough-group x device-type availability config ([f285d58](https://github.com/CommunityTechaid/techaid-server/commit/f285d587c3e7146fcbefbffd266209ac12ac677f))
* **flags:** gate the public journey behind borough-availability-rules ([#170](https://github.com/CommunityTechaid/techaid-server/issues/170)) ([9ab4d24](https://github.com/CommunityTechaid/techaid-server/commit/9ab4d24a1f22adc298dbe9755b76280859b538de))
* **flags:** seed the streamlined-ward-lookup feature flag ([#165](https://github.com/CommunityTechaid/techaid-server/issues/165)) ([3b562e3](https://github.com/CommunityTechaid/techaid-server/commit/3b562e3c7507c81596b3633a1e987797a7505cd8))
* **flags:** seed the tower-hamlets-borough-support feature flag ([#163](https://github.com/CommunityTechaid/techaid-server/issues/163)) ([9141894](https://github.com/CommunityTechaid/techaid-server/commit/91418941782043363f5316acb6c2f2fb7bb5f02f))
* **requests:** enforce the per-referee limit per borough group ([1e90837](https://github.com/CommunityTechaid/techaid-server/commit/1e90837f35bf010bb81d7bd91c861d9113a785d0))


### Bug Fixes

* **filters:** stop a nested OR swallowing the filters beside it ([f1e179a](https://github.com/CommunityTechaid/techaid-server/commit/f1e179a4406a195c9d9626967c8d0aef8d70727a))
* **graphql:** stop the request-limit rejection carrying a second, bogus error ([#171](https://github.com/CommunityTechaid/techaid-server/issues/171)) ([ff887ec](https://github.com/CommunityTechaid/techaid-server/commit/ff887ecf9828e313e3e832abbdcbc9e24567b629))


### Performance Improvements

* **cors:** let browsers cache the graphql preflight, to stop it waking the app ([#172](https://github.com/CommunityTechaid/techaid-server/issues/172)) ([95dd7b0](https://github.com/CommunityTechaid/techaid-server/commit/95dd7b09d6eef66c926f5860a7ef67f982a2fed9))

## [2.6.0](https://github.com/CommunityTechaid/techaid-server/compare/v2.5.3...v2.6.0) (2026-08-13)


### Features

* **gdpr:** run the in-app retention cleanup Friday 18:00 London ([#147](https://github.com/CommunityTechaid/techaid-server/issues/147)) ([8656393](https://github.com/CommunityTechaid/techaid-server/commit/8656393e71caf506df5ffc658a5663b8273bbf5e))


### Bug Fixes

* **delivery:** make ctaReference a device request id end-to-end ([#133](https://github.com/CommunityTechaid/techaid-server/issues/133), [#155](https://github.com/CommunityTechaid/techaid-server/issues/155)) ([#159](https://github.com/CommunityTechaid/techaid-server/issues/159)) ([6e6845c](https://github.com/CommunityTechaid/techaid-server/commit/6e6845cfcede6b99aedf548abce6e874995c2d2c))

## [2.5.3](https://github.com/CommunityTechaid/techaid-server/compare/v2.5.2...v2.5.3) (2026-08-13)


### Bug Fixes

* **kits:** stop every kit being rewritten when its request's collection is loaded ([#149](https://github.com/CommunityTechaid/techaid-server/issues/149)) ([6fc0727](https://github.com/CommunityTechaid/techaid-server/commit/6fc07271bbef9367f1e2b1ceb5a94e539c5e1d7c)), closes [#148](https://github.com/CommunityTechaid/techaid-server/issues/148)


### Performance Improvements

* **kits:** stop unassigning a kit from loading its siblings ([#157](https://github.com/CommunityTechaid/techaid-server/issues/157)) ([b76d91b](https://github.com/CommunityTechaid/techaid-server/commit/b76d91bffb0f1175157e12afae93adeb3055ff14)), closes [#153](https://github.com/CommunityTechaid/techaid-server/issues/153)

## [2.5.2](https://github.com/CommunityTechaid/techaid-server/compare/v2.5.1...v2.5.2) (2026-08-12)


### Bug Fixes

* **gdpr:** grant the api role SELECT on gdpr.donors_to_archive ([#142](https://github.com/CommunityTechaid/techaid-server/issues/142)) ([f25c1fe](https://github.com/CommunityTechaid/techaid-server/commit/f25c1fe2b6e81e2703016dbc39850049074cecdf))
* **gdpr:** supersede the function body carrying stale TEMP-REVERT comments ([#145](https://github.com/CommunityTechaid/techaid-server/issues/145)) ([09e1b68](https://github.com/CommunityTechaid/techaid-server/commit/09e1b68c808c710eb8f4a028903a6118162ac486))

## [2.5.1](https://github.com/CommunityTechaid/techaid-server/compare/v2.5.0...v2.5.1) (2026-08-12)


### Bug Fixes

* **gdpr:** correct retention policy to the team spreadsheet, close the audit-trail gap, and prepare the production cutover ([#138](https://github.com/CommunityTechaid/techaid-server/issues/138)) ([92b78e1](https://github.com/CommunityTechaid/techaid-server/commit/92b78e1ce59860fa323734ed8e3c0613437a76f4))

## [2.5.0](https://github.com/CommunityTechaid/techaid-server/compare/v2.4.3...v2.5.0) (2026-08-11)


### Features

* **delivery:** arrange device request status on booking completion ([1d518f7](https://github.com/CommunityTechaid/techaid-server/commit/1d518f705d158f1fe0a2f432e0f274057b06a2a5))
* **delivery:** arrange device request status on booking completion ([6ea3095](https://github.com/CommunityTechaid/techaid-server/commit/6ea30959b562bea1dd7f3a8b8861238e97fba90b))
* **gdpr:** add startup catch-up trigger and structured per-run stats ([735ab9f](https://github.com/CommunityTechaid/techaid-server/commit/735ab9f153c60978eb5e02b57dffa9ac7e4854b1))
* **gdpr:** add startup catch-up trigger and structured per-run stats ([0ed5221](https://github.com/CommunityTechaid/techaid-server/commit/0ed522151297f771fff295c5f421f850c13ee28d))
* **gdpr:** extend in-app retention job to audit trails, contact name, notes, referring-org contacts ([1f679fe](https://github.com/CommunityTechaid/techaid-server/commit/1f679fe4488dfc6c02c21e2a5be9feea8becebf4))
* **gdpr:** extend in-app retention job to audit trails, contact name, notes, referring-org contacts ([c6fa92f](https://github.com/CommunityTechaid/techaid-server/commit/c6fa92f788e39730589b88947da85d334e8ad786))


### Bug Fixes

* **requests:** count failed collections and deliveries as open everywhere ([#120](https://github.com/CommunityTechaid/techaid-server/issues/120)) ([427bd07](https://github.com/CommunityTechaid/techaid-server/commit/427bd072618870b8aacba49eef83ac3bcd928469))

## [2.4.3](https://github.com/CommunityTechaid/techaid-server/compare/v2.4.2...v2.4.3) (2026-07-29)


### Reverts

* "fix(requests): stop counting failed deliveries against the 3-request limit ([#118](https://github.com/CommunityTechaid/techaid-server/issues/118))" ([#121](https://github.com/CommunityTechaid/techaid-server/issues/121)) ([375acf6](https://github.com/CommunityTechaid/techaid-server/commit/375acf6e76d0de6b90b6a33eb7d244fc7227c4f2))

  #118 and its revert both fall inside this release, so 2.4.3 contains no net change to application behaviour from 2.4.2. Whether a failed collection/delivery counts as an open device request is being decided in [#120](https://github.com/CommunityTechaid/techaid-server/issues/120); the generated "Bug Fixes" entry for #118 has been removed from this section because that fix is not in the release.

## [2.4.2](https://github.com/CommunityTechaid/techaid-server/compare/v2.4.1...v2.4.2) (2026-07-29)


### Bug Fixes

* **organisations:** count open requests, not the transient NEW state ([#113](https://github.com/CommunityTechaid/techaid-server/issues/113)) ([d6ac1a2](https://github.com/CommunityTechaid/techaid-server/commit/d6ac1a2753136dbe376364ef140d920eb2d662a7))


### Performance Improvements

* **telemetry:** stop double-ingesting the access log into App Insights ([#115](https://github.com/CommunityTechaid/techaid-server/issues/115)) ([aa960b6](https://github.com/CommunityTechaid/techaid-server/commit/aa960b67fe1bf06cd1f203f581c72388a2550375))

## [2.4.1](https://github.com/CommunityTechaid/techaid-server/compare/v2.4.0...v2.4.1) (2026-07-28)


### Bug Fixes

* **geocoding:** encode the query string so addresses with spaces reach Google ([#106](https://github.com/CommunityTechaid/techaid-server/issues/106)) ([cbf1641](https://github.com/CommunityTechaid/techaid-server/commit/cbf164156db2d0fe13edb9960116e692da762201))
* **test:** stop the test config shadowing the main application.yml ([#108](https://github.com/CommunityTechaid/techaid-server/issues/108)) ([0ff0fa5](https://github.com/CommunityTechaid/techaid-server/commit/0ff0fa527ddd5cdc2c88b9fd0a46113ed8d50534)), closes [#105](https://github.com/CommunityTechaid/techaid-server/issues/105)


### Performance Improvements

* **device-requests:** join-fetch the eager contact instead of one select per row ([#107](https://github.com/CommunityTechaid/techaid-server/issues/107)) ([f3c444e](https://github.com/CommunityTechaid/techaid-server/commit/f3c444e5fb65c835c481560da8be3d274dcf3879))

## [2.4.0](https://github.com/CommunityTechaid/techaid-server/compare/v2.3.0...v2.4.0) (2026-07-22)


### Features

* **kits:** guard blocking-flag sub-statuses server-side in shadow mode ([#90](https://github.com/CommunityTechaid/techaid-server/issues/90)) ([#94](https://github.com/CommunityTechaid/techaid-server/issues/94)) ([09613b5](https://github.com/CommunityTechaid/techaid-server/commit/09613b590a20eb7b3431a73533db46b23308ff34))


### Bug Fixes

* **db:** bring gdpr.performgdprcleanup() under version control ([#87](https://github.com/CommunityTechaid/techaid-server/issues/87)) ([1a90d08](https://github.com/CommunityTechaid/techaid-server/commit/1a90d0877987605ec3044a3e1b2cbc250ab483e8))
* **db:** converge five UAT/production schema divergences ([#91](https://github.com/CommunityTechaid/techaid-server/issues/91)) ([#99](https://github.com/CommunityTechaid/techaid-server/issues/99)) ([12e3f84](https://github.com/CommunityTechaid/techaid-server/commit/12e3f84fa42fbaa24b471c71465bbd597cdd442f))
* **gdpr:** include parentless donors in retention ([#93](https://github.com/CommunityTechaid/techaid-server/issues/93)) ([#97](https://github.com/CommunityTechaid/techaid-server/issues/97)) ([939f457](https://github.com/CommunityTechaid/techaid-server/commit/939f4579deab06a84bb02ca48dfb1b074826cca3))

## [2.3.0](https://github.com/CommunityTechaid/techaid-server/compare/v2.2.0...v2.3.0) (2026-07-21)


### Features

* wipe-cert status-progression guard ([#68](https://github.com/CommunityTechaid/techaid-server/issues/68)) ([4dd1078](https://github.com/CommunityTechaid/techaid-server/commit/4dd10781c9d8d3b6347d6971d6e43e8d4c6ae817))
* wipe-cert status-progression guard ([#68](https://github.com/CommunityTechaid/techaid-server/issues/68)) ([#81](https://github.com/CommunityTechaid/techaid-server/issues/81)) ([4dd1078](https://github.com/CommunityTechaid/techaid-server/commit/4dd10781c9d8d3b6347d6971d6e43e8d4c6ae817))


### Bug Fixes

* **db:** converge the gdpr schema in fresh databases with the live one ([7ef5ee5](https://github.com/CommunityTechaid/techaid-server/commit/7ef5ee5ddd288529a60a956b7e34b2a0c9604dec))
* stop the stale-intake sweeper re-emailing declined device requests ([63495cf](https://github.com/CommunityTechaid/techaid-server/commit/63495cfeaab7d42ee3a8b18d17131627f7a72d78))
* stop the stale-intake sweeper re-emailing declined device requests ([5b6e6cf](https://github.com/CommunityTechaid/techaid-server/commit/5b6e6cf4f5d728350208d4e4a2fb44ff07624c2a))
* stop the stale-intake sweeper re-emailing declined device requests ([#83](https://github.com/CommunityTechaid/techaid-server/issues/83)) ([63495cf](https://github.com/CommunityTechaid/techaid-server/commit/63495cfeaab7d42ee3a8b18d17131627f7a72d78))

## [2.2.0](https://github.com/CommunityTechaid/techaid-server/compare/v2.1.0...v2.2.0) (2026-07-21)


### Features

* add notes support to ReferringOrganisationContact (referees) ([#47](https://github.com/CommunityTechaid/techaid-server/issues/47)) ([b74061e](https://github.com/CommunityTechaid/techaid-server/commit/b74061e8fadf1cb3db4f4f420e2b614e103b143f))
* admin mutation to delete a delivery booking ([b866bd7](https://github.com/CommunityTechaid/techaid-server/commit/b866bd72d852586d64fd659e0c252399491f41f7))
* admin mutation to delete a delivery booking ([d603c1a](https://github.com/CommunityTechaid/techaid-server/commit/d603c1ad91de04bde8c35afd2e62ec3af16703e3))
* attach calendar invite (.ics) to the booking confirmation email ([2fc668f](https://github.com/CommunityTechaid/techaid-server/commit/2fc668f9c93f68b489e5d6a04636e4b6ad7da541))
* attach calendar invite (.ics) to the booking confirmation email ([9a7b35f](https://github.com/CommunityTechaid/techaid-server/commit/9a7b35f1bae9cbfc96d84ee07e1b235b33ad0b5e))
* feature flags, delivery-slots admin API, and booking confirmation email ([#52](https://github.com/CommunityTechaid/techaid-server/issues/52)) ([b322131](https://github.com/CommunityTechaid/techaid-server/commit/b3221311ab71a253982cdf566cf369731342115b))
* harden the public delivery-booking mutation ([a3a8d07](https://github.com/CommunityTechaid/techaid-server/commit/a3a8d070267b642e8388cba7199107b74d8f2dfe))
* harden the public delivery-booking mutation ([#55](https://github.com/CommunityTechaid/techaid-server/issues/55)) ([40ac6aa](https://github.com/CommunityTechaid/techaid-server/commit/40ac6aa470b498e798c59e7690ae3c76dcd73333))
* match delivery bookings to device requests in the admin view ([99b750a](https://github.com/CommunityTechaid/techaid-server/commit/99b750ab88d15bf7251a643215eec506090805ad))
* match delivery bookings to device requests in the admin view ([26d2da0](https://github.com/CommunityTechaid/techaid-server/commit/26d2da0f8dd4d37c826a9120c6a479a116a9b915))
* one upcoming delivery booking per CTA reference ([e3933e5](https://github.com/CommunityTechaid/techaid-server/commit/e3933e514d3620845d60ac79a4465751aef3f080))
* public delivery-booking GraphQL API (availability + submit) ([#51](https://github.com/CommunityTechaid/techaid-server/issues/51)) ([e3cc829](https://github.com/CommunityTechaid/techaid-server/commit/e3cc829abf17b088960ce42f28fda8a616f7901e))
* seed the update-scanner feature flag ([#82](https://github.com/CommunityTechaid/techaid-server/issues/82)) ([b6831f1](https://github.com/CommunityTechaid/techaid-server/commit/b6831f1e893f3a25572a95d85ad675658b4b0b97))
* turnstile verification, per-IP throttle and flag enforcement on submitDeliveryBookingPublic ([a4a4100](https://github.com/CommunityTechaid/techaid-server/commit/a4a4100a38171e578685ed322f7fb2c874f0de82))
* turnstile verification, per-IP throttle and flag enforcement on submitDeliveryBookingPublic ([7b11db7](https://github.com/CommunityTechaid/techaid-server/commit/7b11db72cf5ca2d3941a09f8a7fb17dba09762f5))


### Bug Fixes

* clear device request collectionDate on explicit null ([#45](https://github.com/CommunityTechaid/techaid-server/issues/45)) ([9f5c5f4](https://github.com/CommunityTechaid/techaid-server/commit/9f5c5f424adcfa2eb7d5c2b43e8538e552ad972c))
* Flyway baseline for unmanaged schema; default ddl-auto to validate ([#49](https://github.com/CommunityTechaid/techaid-server/issues/49)) ([76b092f](https://github.com/CommunityTechaid/techaid-server/commit/76b092f8e237226c56a4c254e63bbdbad1ca286c))
* ktlint violations in delivery admin resolvers ([#53](https://github.com/CommunityTechaid/techaid-server/issues/53)) ([84bb89f](https://github.com/CommunityTechaid/techaid-server/commit/84bb89f674d791588485742179d4a65d192ae5b0))

## [2.1.0](https://github.com/CommunityTechaid/techaid-server/compare/v2.0.0...v2.1.0) (2026-06-04)


### Features

* log GraphQL errors with input variables ([49a0a3c](https://github.com/CommunityTechaid/techaid-server/commit/49a0a3c4fef5f755dea6c9757bdb054ef567e368))


### Bug Fixes

* accept numeric lotId/locationCode/serialNo on kit inputs ([ba8b276](https://github.com/CommunityTechaid/techaid-server/commit/ba8b2768c1d75a6930eb2b45256b5f8e366bc7a5))
* accept numeric values in String input fields ([dde5891](https://github.com/CommunityTechaid/techaid-server/commit/dde58914c34cee0d3bb78eddd761e2777a457754))
