Backend errors and logs are available in **School LU - Errors & Logs**, linked
from the main dashboard. The dashboard initially shows ERROR and WARN entries;
use the Log level selector to include other messages. Exceptions display their
stack traces, including causes. Expand an entry to inspect its fields.

In Grafana Explore, select **Loki** and query:

```logql
{service_name="school-lu", level="ERROR"} | json
```

The app writes rotating Logstash JSON files to the `app_logs` volume. Alloy
tails the active file and forwards entries to Loki. Each exception is one JSON
entry, so its stack trace stays together. Loki retains logs for 14 days; local
file archives are limited to 7 days and 100 MB. Alloy read offsets and Loki data
persist across container restarts. Collection begins with this deployment;
existing console logs are not imported.

Run the normal backend deployment and restart workflows to activate the setup.
The restart workflow starts Loki and Alloy and recreates Grafana to load its
provisioned datasource and dashboards. For local Compose deployments, rebuild
the app and start all services with `docker compose up -d --build`, using the
existing environment variables. No additional credentials or published ports
are needed for Loki or Alloy.

**User Management** is linked from the overview. Search by email or username,
then click an account ID to select it. The dashboard includes registered accounts
and temporary sessions, permission grant/revoke controls, and exercise-history
status and removal actions. Use the exercise ID editor to add a missing history
entry. Edits use the current timestamp; the API also accepts an explicit ISO-8601
`timestamp`. Increase the Users or History offset to view the next page. Refresh
after a confirmed action to see the updated state.

The new datasource uses the existing `GRAFANA_ISSUE_KEY`, populated from
`secrets.BACKEND_GRAFANA_ISSUE_KEY`, and forwards `X-Grafana-User`. Both that key
and the configured `APP_GRAFANA_ISSUE_USER` must match for every request. No new
secret is required. Recreate Grafana when deploying to load the datasource,
dashboard, and POST action allowlist.

Backend management routes use `/management/grafana` for Grafana and `/management`
for authenticated browser managers. Browser requests retain CSRF protection and
require `MANAGE_USER_ACCESS`; permission edits additionally require
`MANAGE_USER_PERMISSION`, and history edits require `MANAGE_USER_CONFIG`.

| Method | Path after the management prefix | Purpose |
| --- | --- | --- |
| GET | `/users?query=&kind=ALL&offset=0&limit=50` | Search email/username; kind can be ALL, REGISTERED, TEMPORARY |
| POST | `/users/{id}/access` | Set access with `{"enabled":false}` or `true` |
| GET | `/users/{id}/permissions` | List available permissions and current grants |
| POST | `/users/{id}/permissions` | Grant/revoke with `{"permission":"MANAGE_EXERCISE","grant":true}` |
| GET | `/users/{id}/history?offset=0&limit=100` | Read exercise history |
| GET | `/users/{id}/history-entry/{exerciseId}` | Inspect an exercise, including one absent from history |
| POST | `/users/{id}/history/{exerciseId}` | Add/update with `{"status":"SUCCESS"}`; optional `timestamp` |
| POST | `/users/{id}/history/{exerciseId}/remove` | Remove a history entry |
| GET | `/logs?userId=0&offset=0&limit=100` | Read the audit trail; userId=0 selects all accounts |

History statuses are SUCCESS, FAILED, and SKIP. List requests are limited to 200
rows. Password hashes and temporary bearer tokens are never returned or audited.
Disabling a registered account rejects existing authenticated sessions on their
next request. Temporary sessions use a separate `suspended` column, preserving
their locked credentials and identity while rejecting cookie resume and linking.
Re-enabling an expired temporary session does not extend its lifetime.

`LogData` / `LogTable` persist the audit trail in PostgreSQL's `log` table with
type, title, details, timestamp, actor, and optional target user ID. Management
mutations and their before/after audit records commit together. Account creation,
login/logout, temporary-session linking/expiry, exercise-history changes, and
successful application mutations also write audit entries. Request bodies,
cookies, secrets, and query strings are excluded from generic HTTP entries.
The table has no automatic retention policy, and target IDs survive temporary
account deletion. The application adds the table and `user.suspended` column on
startup through its existing automatic schema migration.

The Errors & Logs dashboard includes the latest 100 audit records. The selected
account's audit trail is also shown in User Management. PostgreSQL audit history
is independent of Loki's application-log retention.
