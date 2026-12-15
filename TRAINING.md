# Temporary training accounts

Send cookies on every API call. For writes, fetch `GET /csrf` and send the returned token in the `X-XSRF-TOKEN` header with the CSRF cookie.

1. Start with `GET /learn/restore` and wait for the cookie before starting parallel requests. The first anonymous training or history request creates an account. Signed-in users keep their regular progress.
2. Call `GET /me`. When `fake` is true, display `name` as the private five-character linking code and `expiresAt` as the expiry time. Before the first training request, an anonymous call to `/me` returns 401.
3. On another device, send `POST /learn/link` with JSON such as `{"code":"A3B7Z"}`. The response contains `code` and `expiresAt` and sets the HttpOnly training cookie. Anyone with the code can access that account's training history. Linking replaces the device's previous temporary account without merging progress. Signed-in users receive 409. Unknown and expired codes return 404.
4. Use `POST /logout` to remove the device cookie. Other linked devices remain connected.

Temporary accounts use a disabled password credential with a dedicated prefix and a random device access secret. The username and email are unique. The existing user schema needs no migration. The first request each UTC day renews `lastLogin`. Accounts expire 30 days after that timestamp and are rejected immediately on expiry. The daily job runs at 03:00 UTC by default. Override `app.training.cleanup-cron` to change it. Foreign keys cascade deletion to saved training state and history.

## Registration

Send `"keepProgress": true` in the `POST /register` JSON body to copy the current temporary account's exercise statuses, original timestamps, saved training state, and history settings. Omitting the field or setting it to false starts fresh, as does registering without an active temporary account. Successful registration clears the temporary cookie on this device. Failed registration preserves it. Other linked devices continue using the original temporary account until it expires.

## Rate limits

Configure `app.security.rate-limit` in `src/main/resources/application.yml`. Each IP has independent budgets for `requests`, `temporary-creation`, `registration`, and `linking`. Each has positive integer settings `per-10-min`, `per-hour`, `per-day`, and `per-week`. Fixed windows align to UTC and weeks start Monday. HTTP 429 responses include `Retry-After` in seconds.

Every request counts toward the general limit. Creation of a new temporary account consumes a separate slot. Resuming one does not. Registration and linking attempts count after request validation, including failed attempts.

Counters live in memory per application instance and reset at restart. The server tracks up to 100,000 IP and action pairs and rejects new pairs at capacity until expired entries are cleared. When deploying behind a proxy, configure Tomcat's trusted proxy addresses and have the proxy overwrite incoming forwarding headers so the server sees the client IP.
