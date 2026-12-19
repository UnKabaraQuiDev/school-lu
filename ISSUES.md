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

An authenticated user with `MANAGE_EXAM` can send `PATCH /issues/{id}` with
`{"status":"RESOLVED"}`. Other supported statuses are `INVALID` and `SUBMITTED`.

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
