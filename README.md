# BugTracker

An offline-first Android bug tracker (in the spirit of GitHub Issues / Jira Mobile).
Users can create, read, update and delete issue tickets with or without a connection;
changes are stored in **Room** and synced to a REST backend with **Retrofit** + **WorkManager**.

## Running

```bash
# 1. Start the mock backend (json-server) on the host machine
npx json-server server/db.json --port 3000

# 2. Run the app on an emulator (10.0.2.2 = the host machine)
./gradlew :app:installDebug

# Point at another backend:
./gradlew :app:installDebug -PapiBaseUrl=https://my-backend.example.com/api/
```

Tests: `./gradlew :app:testDebugUnitTest` (JVM) and
`./gradlew :app:connectedDebugAndroidTest` (Room DAO tests, needs a device/emulator).

## Architecture

```
UI (Activities + ViewBinding)  ─►  ViewModels (StateFlow, SavedStateHandle)
                                        │
                                        ▼
                               IssueRepository  ── single source of truth = Room
                               │            │
                        IssueDao/DraftDao   IssueApi (Retrofit)
                               ▲            ▲
                               └─ SyncWorker (WorkManager) ─┘
```

| Package | Contents |
|---|---|
| `data.local` | `IssueEntity`, `IssueDraftEntity`, `IssueDao`, `BugTrackerDatabase` |
| `data.remote` | `IssueApi`, `IssueDto`, `NetworkModule` |
| `data` | `IssueRepository` (CRUD + sync engine) |
| `sync` | `SyncWorker`, `SyncScheduler` |
| `ui` | List / edit screens and ViewModels |

### Room schema (`app/schemas/`)

`issues`

| Column | Type | Notes |
|---|---|---|
| `local_id` | INTEGER PK autoincrement | stable id before the server assigns one |
| `remote_id` | TEXT, unique, nullable | server id |
| `client_id` | TEXT, unique | UUID, used to de-duplicate creates whose response was lost |
| `title`, `description` | TEXT | |
| `priority` | TEXT | `LOW / MEDIUM / HIGH / CRITICAL` |
| `status` | TEXT | `OPEN / IN_PROGRESS / RESOLVED / CLOSED` |
| `created_at`, `updated_at` | INTEGER | epoch millis; `updated_at` doubles as an optimistic-lock version |
| `sync_state` | TEXT, indexed | `SYNCED / PENDING / PENDING_DELETE` |
| `sync_attempts`, `last_sync_error` | INTEGER, TEXT | retry bookkeeping |

`issue_drafts` (v2, added via `AutoMigration(1, 2)`): unsubmitted form contents keyed by the
edited issue's `local_id` (or `-1` for a new issue).

### Offline CRUD and sync

* Every write goes to Room first and is marked `PENDING` (or `PENDING_DELETE`, a hidden tombstone),
  then a one-off `SyncWorker` is enqueued with a `CONNECTED` network constraint.
* A sync pass **pulls** `GET /issues` and merges it in one transaction (local unsynced edits win;
  synced rows missing on the server are deleted), then **pushes** the queue (`POST` when there is
  no `remote_id`, otherwise `PUT`; `DELETE` for tombstones).
* `markSynced` only succeeds if `updated_at` didn't change during the request, so edits made while
  an upload is in flight are never overwritten.

### In-progress submissions across lifecycle changes

| Situation | Mechanism |
|---|---|
| Rotation / config change | `IssueEditViewModel` survives |
| Process death in background | form mirrored into `SavedStateHandle` |
| User leaves the screen, app killed, crash | draft flushed to Room in `onStop()`, restored with "Discard" snackbar |
| Save tapped, then screen closed immediately | repository writes in an application-scoped coroutine, not `viewModelScope` |
| Double-tap on Save | `isSaving` guard |
| App killed before sync | queue lives in Room; WorkManager persists the request; app start also enqueues a sync |

### Retry mechanism for failed syncs

1. **WorkManager backoff**: transient failures return `Result.retry()` →
   exponential backoff starting at 30 s, run only when the network is connected,
   capped at 6 runs per request.
2. **Network errors** (`IOException`) stop the pass immediately without consuming item retries.
   `SyncErrorClassifier` treats 5xx / 408 / 429 as transient; any other 4xx (validation, auth,
   conflict) parks that item immediately instead of backing off the whole queue (fixed in v1.1).
3. **Per-item budget**: each failed upload increments `sync_attempts`; after 5 the item is parked so
   one bad ticket can't block or drain the battery. The list shows a "Sync failed" badge and a
   banner with **Retry**, which resets the budget and runs `syncNow()` (`ExistingWorkPolicy.REPLACE`).
4. **Periodic sync** every 15 minutes picks up anything left over and pulls teammates' changes.
5. Editing an issue resets its retry budget.

## Git workflow

Branching model (Git-flow):

* `main` — released code only, every release tagged (`v1.0`, `v1.1`, …)
* `develop` — integration branch
* `feature/*` — one branch per feature, merged into `develop` with `--no-ff`
* `hotfix/*` — branched from `main` for urgent fixes, merged into `main` **and** `develop`

```bash
git init -b main
git checkout -b develop
git checkout -b feature/room-database      # work, commit
git checkout develop && git merge --no-ff feature/room-database
# ... feature/retrofit-sync, feature/issue-ui ...
git checkout main && git merge --no-ff develop
git tag -a v1.0 -m "BugTracker 1.0"

git checkout -b hotfix/sync-non-retryable-errors main   # urgent fix, commit
git checkout main && git merge --no-ff hotfix/sync-non-retryable-errors
git tag -a v1.1 -m "BugTracker 1.1"
git checkout develop && git merge --no-ff hotfix/sync-non-retryable-errors

# Publish
git remote add origin https://github.com/<user>/BugTracker.git
git push -u origin main develop
git push origin --all     # feature/hotfix branches
git push origin --tags    # v1.0, v1.1
```
