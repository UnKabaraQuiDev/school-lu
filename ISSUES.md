# Issue reports

The shared site header opens `/report.html` in a new tab. Exam references omit the
`/exam-db/` prefix. A viewer adds the exercise index within the exam and the
document type, such as `CB/PHYSI/2009/SUMMER_NORMAL_VFRENCH/2/solution`.
The site sends no source query string, fragment or account details.

## API

Fetch `GET /csrf` and send the returned CSRF header and session cookies with requests.

`POST /issues` accepts anonymous reports. The request body is JSON.

```json
{
  "reference": "CB/PHYSI/2009/SUMMER_NORMAL_VFRENCH/2/solution",
  "kind": "ASSOCIATION",
  "message": "Solution belongs to exercise 3",
  "comment": "Check the labels on the second diagram."
}
```

Choose `CROP`, `ASSOCIATION`, `CONTENT` or `OTHER`. Only `OTHER` requires a
message. The maximum lengths are 300 characters for the reference, 240 for the
message and 700 for the comment. The response is HTTP 201 with the issue ID and
`SUBMITTED` status. The `app.security.rate-limit.reports` settings limit submissions by IP.

An authenticated user with `MANAGE_ISSUE` can fetch `GET /issues` (optionally
with `?status=SUBMITTED`) and send `PATCH /issues/{id}` with
`{"status":"RESOLVED"}`. Other supported statuses are `INVALID` and `SUBMITTED`.
Grant `MANAGE_ISSUE` to users responsible for handling reports.

## Grafana

The provisioned **School LU Issues** dashboard lists reports with a status filter,
status totals, and Resolve, Invalidate and Reopen buttons. The table refreshes
once every 30 seconds. Grafana calls the issue API through its authenticated
JSON API data source proxy.

Deployment passes the `BACKEND_GRAFANA_ISSUE_KEY` GitHub Actions secret to
both Grafana and the backend as `GRAFANA_ISSUE_KEY`. Grafana stores the key as
an encrypted datasource header and forwards the authenticated Grafana login.
The backend accepts these requests only with the correct key and the configured
`GRAFANA_USERNAME`. For local Compose deployments, set both environment variables
alongside the existing Grafana password. Grafana action URLs use the configured
public URL. Set the `BACKEND_GRAFANA_HOST` GitHub Actions variable to the public Grafana
hostname. Deployment constructs `http://GRAFANA_HOST:GRAFANA_PORT/`. Set the
optional `BACKEND_GRAFANA_ROOT_URL` variable to override the complete URL for
HTTPS or a reverse proxy.

The `school_issues_status` Prometheus gauge reports totals by status.

## Notifications

Set these variables in the server's Docker Compose environment and recreate the app.
For a standalone Spring process use `APP_NTFY_URL` and `APP_NTFY_TOKEN`.

```dotenv
NTFY_URL=https://ntfy.example.org/school-issues
NTFY_TOKEN=
```

Use a private topic URL including the topic name. Supply a publish token when
the server requires one. The notification includes all report fields, the issue
ID, submission time and status. Treat the message and comment as user input.

The backend creates the PostgreSQL `issue` table on startup. It checks for
undelivered reports every ten seconds and marks them notified after an HTTP
2xx response. Without a configured URL, reports remain in the database until
notifications are enabled. A failed delivery is retried on the next pass.
Delivery can repeat if the process stops between publishing and saving the flag.
