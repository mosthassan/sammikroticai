# SamMikrotik - Agent Memory & Operating Guidelines

## Identity & Mission
SamMikrotik is a production-grade, offline-first, IFRS-compliant double-entry accounting and financial management Android application designed specifically for Internet Service Providers (ISPs) and wireless network distributors.

Brand Name: `AppBrand.NAME = "SamMikrotik"`

## Build & Test Commands
- Compile Applet: `compile_applet` tool
- Run Unit & Robolectric Tests: `run_command(CommandLine="gradle :app:testDebugUnitTest", Cwd="/")`
- Linting: `lint_applet` tool (only when specifically needed)

## Environment Limitations & Decisions
- Environment: Cloud-based Android Linux build environment.
- No direct ADB/emulator connection for the agent. Emulation is streamed to the user via browser.
- Tests must be fast, local JVM Robolectric and JUnit tests.
- Database: Room with KSP. Schema export enabled in `app/schemas`.
- Architecture: Unidirectional Data Flow (UDF), MVVM, Single Activity with Jetpack Compose (M3), Kotlin Coroutines and StateFlow.

## Absolute Prohibitions (Never Violate)
1. **Never use `OnConflictStrategy.REPLACE`** on any financial or ledger tables.
2. **Never use `fallbackToDestructiveMigration`** anywhere in database configuration.
3. **Never use `Double` or `Float`** for monetary amounts or exchange calculations. Always use `Long` minor units (`Money`) and integer micro-rates.
4. **Never generate document or transaction numbers** using `System.currentTimeMillis()` or random generators. Always use atomic sequential numbering per `(docType, fiscalYear)`.
5. **Never hard-delete** any financial document or journal entry. Edits and cancellations are strictly handled via reversal entries + new entries.
6. **Never match accounting types or accounts by string text/contains**. Always use typed enums and fixed chart-of-accounts codes.
7. **Never store derived balances** as source of truth. The ledger entries (`journal_lines`) are the single source of truth.
8. **Never bypass `LedgerWriter`**. All journal writes must go through this single pipeline.
9. **Never swallow exceptions** inside financial transactions (`try/catch` must not hide posting failures).
10. **Never use arbitrary percentage estimates** for Cost of Goods Sold. Service-based costing (account 5101) is fed solely by direct upstream ISP payment vouchers (e.g., Starlink, bulk fiber). Card inventory is tracked by quantities only.

## Environment Limitations & Decisions (Updated)
- Environment: Cloud-based Android Linux build environment (always use `gradle`, never `./gradlew`).
- No direct ADB/emulator connection for the agent. Emulation is streamed to the user via browser.
- **Robolectric Offline Container Constraint:** The build container pre-caches Android 13 (`sdk = [33]`) and Android 14 (`sdk = [34]`) `android-all-instrumented` jars; **always annotate new Robolectric tests with `@Config(sdk = [34])`** (never `sdk = [36]`).
- Database: Room with KSP (`AppDatabase`, migrations up to `MIGRATION_5_6`, `AiTrainingDao`). Schema export enabled in `app/schemas`.
- Architecture: Unidirectional Data Flow (UDF), MVVM, Single Activity with Jetpack Compose (M3), Kotlin Coroutines and StateFlow.
- **R8 Full Mode Safety:** `proguard-rules.pro` uses `-repackageclasses 'o'`. Annotate all JSON/DTO/Firestore/Config models with `@Keep` (from `androidx.annotation.Keep`).

## Firebase AI Logic, Knowledge Rules & Training Architecture
- **AI Backend & Model & App Check:** All cloud AI calls (`FirebaseNetworkAgent`, `FirebaseErpAssistant`, `WifiSpectrumViewModel`) MUST use `Firebase.ai(backend = GenerativeBackend.googleAI())` via `FirebaseAiModelPolicy` with primary model `"gemini-3.8-flash"` and selective automatic fallback to `"gemini-3.5-flash-lite"` (triggered ONLY on model unavailability/deprecation `404`/`no longer available` or quota/capacity `429`/`503`/`overloaded`; never use retired `gemini-2.5-flash` or `gemini-1.5-*`). App Check / Play Integrity (`403`), geo-block, offline, timeout, and cancellation errors MUST fail fast so Super Admin diagnostics stay transparent. `MainActivity.onCreate()` calls `configureAppCheck(this, intent)` which uses `DebugAppCheckProviderFactory` (with synchronous `.commit()`) in debug builds and `PlayIntegrityAppCheckProviderFactory` (or `RecaptchaAppCheckProviderFactory` if `recaptcha_site_key` is defined) in release builds — preserve App Check, Play Integrity, Firestore rules, encryption, and `ai_knowledge_rules` intact.
- **Security & Accounting Integrity Guardrail:** Never modify IFRS double-entry accounting architecture (`LedgerWriter`, `PostingRules`, `LedgerInvariants`, treasuries, Room schemas/migrations) or weaken any previously hardened Google Play security controls (zero hardcoded secrets/keys, strict AES-256 encryption, PII sanitization, Firestore rules, Play Integrity) when performing AI or network updates.
- **Knowledge Grounding (`ai_knowledge_rules`):** `AiTrainingRepository.fetchActiveKnowledgeRules()` fetches active rules/examples from Firestore `ai_knowledge_rules` (with local SharedPreferences cache fallback) and `FirebaseNetworkAgent` injects them + sanitized `LiveRouterContextSnapshot` directly into `systemInstruction`.
- **PII Protection:** Always sanitize prompts, responses, and training feedback via `AiPiiSanitizer` before Room persistence (`ai_training_examples`), JSONL export, or Firestore sync (`ai_training_submissions`).
- **Allowlisted Copilot Actions:** `RouterOSCopilotEngine` + `RouterOSCopilotExecutor` execute strictly typed `CopilotActionType` commands (never arbitrary CLI injection); `SENSITIVE_DESTRUCTIVE` actions require explicit confirmation gate (`أوافق`).
- **Super Admin Diagnostics:** `AIAssistantViewModel` exposes `_offlineFallbackReason` exclusively when `AdminAuthPolicy.isAdmin(...)` is true, showing `[AppCheck/403]` (with build mode/provider + local debug token hint in debug), `[Geo-blocked]`, `[Model error]`, or exception details beneath the offline fallback banner in `LiveRouterContextBanner`.

## Network Monitoring, VLAN Telemetry & Outage Watchdog
- **VLAN & AP Monitoring (`VlanTelemetryService`, `VlanMonitorTabSection`, `RouterOSCopilotExecutor`):**
  - **Strict Active Client Counting (No DHCP/ARP Inflation):**
    - On **Hotspot VLANs** (matched via `/ip/hotspot/print` or active sessions): counts **exclusively** `/ip/hotspot/active/print` as real connected clients (`connectedClients`); DHCP leases only enrich `hostName` for matching active MACs and never inflate `totalConnectedCount`.
    - On **Non-Hotspot VLANs** (direct broadcast): counts **only** currently live devices (`/interface/bridge/host/print` non-local/valid entries, bound `/ip/dhcp-server/lease/print` entries with `last-seen < 3m`, and `status == "reachable"` ARP entries; `stale`/`failed` ARP and `>= 3m` DHCP leases are excluded).
    - **Separate Waiting Devices:** Unauthenticated or idle DHCP leases are isolated in `VlanTelemetryCard.waitingDhcpClients` and displayed separately in the VLAN details sheet under `"أجهزة DHCP بالانتظار (غير نشطة)"` — never added to `totalConnectedCount` or `totalUniqueClients`.
    - **Global Deduplication:** `VlanTelemetrySnapshot.totalUniqueClients` deduplicates active `connectedClients` across running non-disabled VLANs (`isActiveHealthy`) by normalized MAC (`dedupeKey`).
  - Computes live RX/TX throughput via `/interface/monitor-traffic`, caches snapshots for 25s to protect router CPU, and integrates read-only `CopilotActionType.VLAN_STATUS_OVERVIEW`.
- **Smart Infrastructure Outage Watchdog (`DeviceOutageWatchdog`, `InfrastructureOutageClassifier`, `DeviceOutageWorker`):**
  - Strictly isolates saved `NetworkDevice` + verified `RouterNeighborDevice` (MNDP/CDP) while excluding subscriber IPs/MACs (Hotspot active, DHCP leases, ARP clients, subscriber CIDRs).
  - Applies consecutive-failure debouncing (2–3 checks) + recovery notifications with downtime duration; pauses counters if the main router is unreachable or `CPU > 85%`.
  - Runs lightweight foreground lifecycle polling (`ProcessLifecycleOwner`) + Play-compliant `WorkManager` periodic checks (`15m`, `NetworkType.CONNECTED`).
  - Alerts post to `NotificationChannels.CHANNEL_NETWORK_OUTAGES` + `NotificationCenterScreen` with deep-link `NotificationChannels.DEEP_LINK_DEVICE_MONITOR`.
- **Owner-Only Interactive RouterOS API Terminal (`RouterOsTerminalEngine`, `RouterOsTerminalCommandHelper`, `MikrotikApiClient.executeTerminalCommandStreaming`, `RouterTerminalScreen`, `RouterTerminalViewModel`):**
  - Strictly restricted to `AppUserRole.NETWORK_OWNER` via `RoleAccessPolicy.canAccessRouterOsTerminal(role)` (hidden from `DISTRIBUTOR_AGENT` and `POS_MERCHANT`, enforced at `DashboardScreen`, `MikrotikOperationsScreen`, `MainActivity`, and `RouterTerminalScreen`/`RouterTerminalViewModel`).
  - Zero external libraries: runs directly over native `MikrotikApiClient` TCP binary protocol with live `!re` streaming, Monospace tabular/key-value rendering, red `!trap` error cards, real `/cancel` (`Ctrl+C`) interruption, and transparent `.id` lookup when `where` is used on `set`/`remove`/`enable`/`disable`.
  - Destructive commands (`/system reset-configuration`, `/system shutdown`, `/system reboot`, `/file remove`, unconditioned/wildcard `remove`, `/user remove`, disabling API service) are intercepted with an explicit confirmation dialog requiring typing **`أوافق`**.
  - Local command history (max 50 entries) sanitizes passwords, VPN secrets, preshared keys, private keys, and tokens to `<SECRET>` via `RouterOsTerminalEngine.sanitizeCommandForHistory`.
  - Hybrid "مساعد الأوامر" (`RouterOsTerminalCommandHelper`) uses `FirebaseAiModelPolicy` (`gemini-3.8-flash` -> `gemini-3.5-flash-lite`) + instant offline Arabic intent engine, populating ONLY the input field without auto-executing; `!trap` error cards provide one-tap sanitized handoff to `AIAssistantScreen` (`NETWORK_COPILOT`).

## Key Learnings & Status
- Phase 1: Accounting core, SQLite triggers, Room DB, pure posting rules, invariants validator, design system, verification/inspection screens, and comprehensive test suite established.
- Phase 2: Dual-mode Sam AI Assistant (`NETWORK_COPILOT` + read-only `ERP_ACCOUNTING`), PII sanitizer, Room `MIGRATION_5_6` training drafts, admin `ai_knowledge_rules` promotion & JSONL export, `Firebase.ai(backend = GenerativeBackend.googleAI())` & Super Admin error diagnostics.
- Phase 3: Deep VLAN & AP telemetry tab (`VlanMonitorTabSection`) + Sam AI `VLAN_STATUS_OVERVIEW` integration + strict Hotspot-only vs live non-Hotspot active client counting (`waitingDhcpClients` separated, global active MAC deduplication).
- Phase 4: Smart Infrastructure Outage Watchdog (`DeviceOutageWatchdog` + `DeviceOutageWorker` + `DeviceOutageWatchdogSection`) with strict subscriber isolation, anti-flap debouncing, recovery alerts, and Notification Center deep linking.
- Phase 5: Vouchers Tab 3 Exchange & Transfer UI (`VouchersScreen`, `VoucherExchangeSection`) wired exclusively to existing `AccountingViewModel.postCurrencyExchange` / `LedgerWriter.postCurrencyExchange` / `postTreasuryTransfer` & `voidDocument` without modifying any accounting/ledger architecture; resolves Source/Dest treasuries & derived FX rates directly from `journal_lines`.
- Phase 6: Migrated all Firebase AI Logic services (`FirebaseNetworkAgent`, `FirebaseErpAssistant`, `WifiSpectrumViewModel`) and `AiSettings` from retired `gemini-2.5-flash` to `gemini-3.8-flash` with centralized selective fallback (`FirebaseAiModelPolicy`) to `gemini-3.5-flash-lite`, verified Sammi ERP read-only two-phase flow & `party_name` ledger lookup, and preserved Play Integrity, `ai_knowledge_rules`, Room, and IFRS accounting architecture untouched.
- Phase 7: Built Owner-Only Interactive RouterOS API Terminal (`RouterOsTerminalEngine`, `RouterOsTerminalCommandHelper`, `MikrotikApiClient.executeTerminalCommandStreaming`, `RouterTerminalScreen`) with zero external libraries, strict `NETWORK_OWNER` RBAC, `"أوافق"` destructive confirmation gate, secret-sanitized command history, hybrid Arabic Command Assistant (never auto-executes), editable Quick Snippets, and one-tap sanitized `!trap` analysis with Sam AI.
- Phase 8: Upgraded `QuickCardGeneratorScreen` and card batch pipeline with zero external libraries and zero Room/IFRS changes:
  - **Cryptographic Voucher Engine (`CryptographicCardCodeEngine`, `CardStudioRepository`):** Uses `java.security.SecureRandom` exclusively with 8-digit numeric default (quick chips `8`/`10`/`12`), safe alphanumeric alphabet excluding visually ambiguous chars (`0, O, 1, I, L` -> `23456789ABCDEFGHJKMNPQRSTUVWXYZ`), strict anti-pattern filter rejecting leading `'0'`, ascending/descending runs >= 4 (`1234`/`9876`), 3+ consecutive repeats (`555`/`0000`), and simple repeating blocks (`121212`/`123123`), plus global cross-batch deduplication against all historical batches.
  - **Anti-Double-Submit Guard & Full Batch Success View (`CardSubmissionGuard`, `CardStudioViewModel`, `QuickCardBatchSuccessView`):** Locks action buttons immediately (`isActionBusy`) with atomic in-flight + 800ms debounce guard; replaces the input form with a dedicated full-screen `QuickCardBatchSuccessView` on completion until the user explicitly taps `"بدء توليد دفعة جديدة"`.
  - **External Digital Wallet Export (`ExternalWalletFileExporter`, `CardGenerationDestinationMode.EXTERNAL_WALLET`, `CardBatchExportDestination.EXTERNAL_WALLET`):** Exports standard UTF-8 BOM CSV (`Voucher_Code,Password,Profile,Price,Batch_ID,Created_At`) and TXT (one code per line) with separate **Save to Device** (SAF `CreateDocument`) and **Instant Share** (`FileProvider` under `cacheDir/exports/`) buttons, and tags external-wallet batches in `CardStudioScreen` batch history with an accidental double-print warning dialog.
- Phase 9: Upgraded Network Devices (`NetworkDevicesScreen`, `NetworkHubScreen`, `NetworkModels.kt`, `MikrotikApiClient`, `FirestoreSyncManager`) with zero external libraries and zero Room/IFRS/firestore.rules changes:
  - **Multi-Source Deep Discovery (`DeepDeviceDiscoveryEngine`, `MikrotikApiClient.fetchDeepDiscoveryBundle`, `pingSubnetSweepFromRouter`, `DeepDiscoveryTabSection`):** Correlates `/ip/neighbor/print`, `/ip/arp/print`, `/ip/dhcp-server/lease/print`, `/ip/hotspot/ip-binding/print` (`bypassed`), `/ip/address/print`, and `/ip/hotspot/active/print` (strict subscriber isolation); detects non-WDS Ubiquiti NanoStation ARP-NAT/Proxy-ARP (multiple distinct IPs sharing the same MAC without collapsing them) and provides an optional, CPU-guarded (`<= 80%`), cancellable management-subnet Ping Sweep (`<= 254` IPs).
  - **Dual-Layer Live IP Conflict Guard & Next-Free-IP Suggester (`IpConflictGuard`, `AddEditDeviceDialog`):** Hard-blocks duplicate registered IPs and Router self-IPs, displays live router occupancy warnings (ARP/DHCP/Neighbors/Bypassed), suggests the lowest free IP in CIDR ranges, and exposes/preserves the physical `interfaceName` (Port/Interface) field in `AddEditDeviceDialog`.
  - **Lossless `MIKROTIK_DEVICE_BACKUP` v2 & Non-Destructive Smart Merger (`DeviceBackupMerger`, `DataJsonHelper`, `DeviceJsonBackupDialog`):** Exports v2 lossless JSON (v1-compatible, never exporting plaintext passwords), parses multi-version Arabic/English backups safely, merges matching IPs by filling only blank/default fields with live preview & SAF Open/Create file pickers.
  - **Atomic Local Storage & Auto Non-Destructive Cloud Sync (`NetworkRepository`, `FirestoreSyncManager`):** Persists `network_devices.json` via `androidx.core.util.AtomicFile`, prevents empty-file re-seeding, syncs full metadata to `users/{uid}/network_devices/devices_data` with debounced (2s) owner auto-sync, and replaces destructive cloud pull with non-destructive IP-keyed smart merge.



